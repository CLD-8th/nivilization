# 자동 전환
#  전환: 감시 Pod(~1분) + CloudWatch Alarm(백업, 5분) -> Lambda -> 가중치 0:100
#  복귀: EventBridge 1분 주기로 Lambda가 조건 확인 -> 100:0, 하루 3회까지
#        감시 Pod 정상 heartbeat 가 3분 안에 있어야 함 (감시 Pod 가 죽어서 조용한 경우 복귀 안 함)
#  동시 실행: Lambda reserved_concurrent_executions = 1 -> 실행이 하나씩만 돌아 SSM 상태 읽기-수정-쓰기 경합 없음
#            비동기 호출(감시 Pod, Alarm, EventBridge)은 throttle 되면 Lambda 가 자동 재시도, 수동 CLI 호출은 429 면 다시 실행
#  Lambda 는 가중치 규칙의 forward Action 가중치만 바꾸고 나머지 Action 은 보존
# aws_lb_listener_rule.weighted 는 ignore_changes 유지 (Lambda가 바꾼 가중치를 terraform이 되돌리지 않게)

variable "switch_slow_p99_sec" {
  description = "일반 API 장애 전환 기준: 온프레미스 TargetResponseTime p99 (초)"
  type        = number
  default     = 0.5
}

variable "switch_failback_max_rpm" {
  description = "복귀 조건: EKS 일반 API 요청량(분당)이 이 값 미만으로 5분 유지. 온프레미스 안정 처리량의 50%"
  type        = number
  default     = 600 # 부하 테스트로 온프레미스 안정 처리량 측정 후 x0.5 값으로 교체
}

variable "switch_reset_p99_ms" {
  description = "래치 복귀 기준: 감시 Pod 가 잰 온프레미스 p99(ms)가 이 값 미만이어야 복귀. 전환 기준(switch_slow_p99_sec)보다 낮게"
  type        = number
  default     = 300
  validation {
    condition     = var.switch_reset_p99_ms > 0
    error_message = "0 보다 커야 합니다."
  }
}

variable "switch_recovery_minutes" {
  description = "복귀 조건 유지 시간(분): 감시 Pod p99 기준, 실패 신호 없음, 온프레미스 정상, EKS 트래픽 낮음"
  type        = number
  default     = 3
}

data "aws_caller_identity" "current" {}

locals {
  switch_name            = "team05-prod-switch"
  alarm_onprem_down      = "team05-prod-onprem-down"
  alarm_onprem_recovered = "team05-prod-onprem-recovered"
  alarm_eks_low_traffic  = "team05-prod-eks-low-traffic"
  onprem_tg_dimensions = {
    LoadBalancer = aws_lb.hybrid.arn_suffix
    TargetGroup  = aws_lb_target_group.onprem.arn_suffix
  }
  eks_tg_dimensions = {
    LoadBalancer = aws_lb.hybrid.arn_suffix
    TargetGroup  = aws_lb_target_group.eks.arn_suffix
  }
}

# ================= 전환 Alarm (Lambda 직접 호출) =================

# 멈춤: HealthyHostCount 1 미만 2회 연속
resource "aws_cloudwatch_metric_alarm" "onprem_down" {
  alarm_name          = local.alarm_onprem_down
  alarm_description   = "온프레미스 정상 타깃 1 미만 2회 연속 -> 일반 API EKS 전환"
  namespace           = "AWS/ApplicationELB"
  metric_name         = "HealthyHostCount"
  dimensions          = local.onprem_tg_dimensions
  statistic           = "Minimum"
  period              = 60
  evaluation_periods  = 2
  datapoints_to_alarm = 2
  comparison_operator = "LessThanThreshold"
  threshold           = 1
  treat_missing_data  = "missing" # 값 없음 = 판단 보류
  alarm_actions       = [aws_lambda_function.switch.arn]
}

# 느림: TargetResponseTime p99 > 500ms 가 3회 중 2회
resource "aws_cloudwatch_metric_alarm" "onprem_slow" {
  alarm_name          = "team05-prod-onprem-slow"
  alarm_description   = "온프레미스 p99 500ms 초과 3회 중 2회 -> 일반 API EKS 전환"
  namespace           = "AWS/ApplicationELB"
  metric_name         = "TargetResponseTime"
  dimensions          = local.onprem_tg_dimensions
  extended_statistic  = "p99"
  period              = 60
  evaluation_periods  = 3
  datapoints_to_alarm = 2
  comparison_operator = "GreaterThanThreshold"
  threshold           = var.switch_slow_p99_sec
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_lambda_function.switch.arn]
}

resource "aws_lambda_permission" "alarm" {
  for_each = {
    down = aws_cloudwatch_metric_alarm.onprem_down.arn
    slow = aws_cloudwatch_metric_alarm.onprem_slow.arn
  }
  statement_id  = "AllowCloudWatchAlarm-${each.key}"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.switch.function_name
  principal     = "lambda.alarms.cloudwatch.amazonaws.com"
  source_arn    = each.value
}

# ================= 복귀 조건 Alarm (액션 없음, Lambda가 상태만 읽음) =================

# 온프레미스 회복: 정상 타깃 1 이상이 switch_recovery_minutes(기본 3분) 유지
resource "aws_cloudwatch_metric_alarm" "onprem_recovered" {
  alarm_name          = local.alarm_onprem_recovered
  alarm_description   = "복귀 조건: 온프레미스 정상 타깃 1 이상 ${var.switch_recovery_minutes}분 유지"
  namespace           = "AWS/ApplicationELB"
  metric_name         = "HealthyHostCount"
  dimensions          = local.onprem_tg_dimensions
  statistic           = "Minimum"
  period              = 60
  evaluation_periods  = var.switch_recovery_minutes
  datapoints_to_alarm = var.switch_recovery_minutes
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = 1
  treat_missing_data  = "notBreaching"
}

# 트래픽 안정: EKS 일반 API 요청량 < 온프레미스 안정 처리량 50% 가 switch_recovery_minutes(기본 3분)유지
resource "aws_cloudwatch_metric_alarm" "eks_low_traffic" {
  alarm_name          = local.alarm_eks_low_traffic
  alarm_description   = "복귀 조건: EKS 일반 API 요청량이 온프레미스 안정 처리량 50% 미만 5분 유지"
  namespace           = "AWS/ApplicationELB"
  metric_name         = "RequestCount"
  dimensions          = local.eks_tg_dimensions
  statistic           = "Sum"
  period              = 60
  evaluation_periods  = var.switch_recovery_minutes
  datapoints_to_alarm = var.switch_recovery_minutes
  comparison_operator = "LessThanThreshold"
  threshold           = var.switch_failback_max_rpm
  treat_missing_data  = "breaching" # 요청 0건이면 지표가 없음 = 트래픽 낮음
}

# ================= 상태 저장 (래치 유지 시작 시각, 최근 1시간 자동 복귀, 감시 Pod 마지막 실패/heartbeat 시각, 현재 mode) =================
# 동시 실행 1개라 조건부 쓰기 없이 읽기-수정-쓰기 해도 안전
resource "aws_ssm_parameter" "switch_state" {
  name  = "/team05/prod/switch-state"
  type  = "String"
  value = "{}"
  lifecycle {
    ignore_changes = [value] # Lambda가 갱신
  }
}

# ================= Lambda =================
data "archive_file" "switch" {
  type        = "zip"
  source_dir  = "${path.module}/lambda/switch"
  output_path = "${path.module}/.build/switch.zip"
}

resource "aws_cloudwatch_log_group" "switch" {
  name              = "/aws/lambda/${local.switch_name}"
  retention_in_days = 7
}

data "aws_iam_policy_document" "switch_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["lambda.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "switch" {
  name                 = "team05-prod-switch-lambda"
  assume_role_policy   = data.aws_iam_policy_document.switch_trust.json
  permissions_boundary = "arn:aws:iam::${data.aws_caller_identity.current.account_id}:policy/<permissions_boundary>"
}

data "aws_iam_policy_document" "switch" {
  statement {
    sid       = "ModifyWeightedRule"
    actions   = ["elasticloadbalancing:ModifyRule"]
    resources = [aws_lb_listener_rule.weighted.arn]
  }
  statement {
    sid       = "DescribeRules" # 리소스 지정 불가
    actions   = ["elasticloadbalancing:DescribeRules"]
    resources = ["*"]
  }
  statement {
    sid     = "ReadAlarms"
    actions = ["cloudwatch:DescribeAlarms"]
    resources = [
      for n in [local.alarm_onprem_down, local.alarm_onprem_recovered, local.alarm_eks_low_traffic] :
      "arn:aws:cloudwatch:*:${data.aws_caller_identity.current.account_id}:alarm:${n}"
    ]
  }
  statement {
    sid       = "State"
    actions   = ["ssm:GetParameter", "ssm:PutParameter"]
    resources = [aws_ssm_parameter.switch_state.arn]
  }
  statement {
    sid       = "Notify" # 토픽은 switch-alerts.tf
    actions   = ["sns:Publish"]
    resources = [aws_sns_topic.switch_events.arn]
  }
  statement {
    sid       = "Logs"
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${aws_cloudwatch_log_group.switch.arn}:*"]
  }
}

resource "aws_iam_role_policy" "switch" {
  name   = "team05-prod-switch-lambda"
  role   = aws_iam_role.switch.id
  policy = data.aws_iam_policy_document.switch.json
}

resource "aws_lambda_function" "switch" {
  function_name    = local.switch_name
  role             = aws_iam_role.switch.arn
  runtime          = "python3.12"
  handler          = "index.handler"
  filename         = data.archive_file.switch.output_path
  source_code_hash = data.archive_file.switch.output_base64sha256
  timeout          = 15
  memory_size      = 128

  # 동시 실행 제한
  reserved_concurrent_executions = 1

  environment {
    variables = {
      RULE_ARN              = aws_lb_listener_rule.weighted.arn
      TG_ONPREM_ARN         = aws_lb_target_group.onprem.arn
      TG_EKS_ARN            = aws_lb_target_group.eks.arn
      STATE_PARAM           = aws_ssm_parameter.switch_state.name
      DOWN_ALARM            = local.alarm_onprem_down # 알람 리소스를 참조하면 순환 (알람 -> Lambda -> 알람)
      RECOVERY_ALARMS       = join(",", [local.alarm_onprem_recovered, local.alarm_eks_low_traffic])
      RESET_P99_ALARMS      = tostring(var.switch_reset_p99_ms)
      RESET_HOLD_SEC        = tostring(var.switch_recovery_minutes * 60)
      HEARTBEAT_MAX_AGE_SEC = "180" # 감시 Pod heartbeat(1분 주기)가 이보다 오래되면 감시 Pod 죽음으로 보고 자동 복귀 보류
      SNS_TOPIC_ARN         = aws_sns_topic.switch_events.arn
    }
  }

  depends_on = [aws_cloudwatch_log_group.switch, aws_iam_role_policy.switch]
}

# ================= 복귀 평가 1분 주기 =================
resource "aws_cloudwatch_event_rule" "switch_failback" {
  name                = "team05-prod-switch-failback"
  description         = "자동 복귀 조건 1분마다 확인"
  schedule_expression = "rate(1 minute)"
}

resource "aws_cloudwatch_event_target" "switch_failback" {
  rule  = aws_cloudwatch_event_rule.switch_failback.name
  arn   = aws_lambda_function.switch.arn
  input = jsonencode({ action = "evaluate_failback" })
}

resource "aws_lambda_permission" "failback_schedule" {
  statement_id  = "AllowEventBridgeFailback"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.switch.function_name
  principal     = "events.amazonaws.com"
  source_arn    = aws_cloudwatch_event_rule.switch_failback.arn
}

# eks 스택의 감시 Pod(Pod Identity, 역할 team05-prod-pod-switch-watcher)가 lambda:InvokeFunction 대상으로 사용
output "switch_lambda_arn" {
  value = aws_lambda_function.switch.arn
}
 