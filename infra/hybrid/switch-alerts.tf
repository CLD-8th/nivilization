# 전환 알림 (Slack Incoming Webhook) + 전환 Lambda 운영 알람
variable "switch_slack_webhook_url" {
  description = "Slack Incoming Webhook URL (https://hooks.slack.com/services/...)"
  type        = string
  default     = "not-set"
  sensitive   = true
  ephemeral   = true
}

variable "switch_slack_webhook_version" {
  description = "웹훅 URL 을 바꿀 때 +1 (write-only 값은 이 숫자가 바뀔 때만 다시 씀)"
  type        = number
  default     = 1
}

# ================= 알림 (SNS -> 알림 Lambda -> Slack Incoming Webhook) =================
resource "aws_sns_topic" "switch_events" {
  name = "team05-prod-switch-events"
}

resource "aws_secretsmanager_secret" "slack_webhook" {
  name                    = "team05/prod/switch-slack-webhook"
  description             = "전환 알림 Slack Incoming Webhook URL (team05-prod-switch-notify 가 읽음)"
  recovery_window_in_days = 0 # 매일 destroy 후 같은 이름으로 다시 만들 수 있게 즉시 삭제
}

resource "aws_secretsmanager_secret_version" "slack_webhook" {
  secret_id                = aws_secretsmanager_secret.slack_webhook.id
  secret_string_wo         = var.switch_slack_webhook_url
  secret_string_wo_version = var.switch_slack_webhook_version
}

data "archive_file" "switch_notify" {
  type        = "zip"
  source_dir  = "${path.module}/lambda/switch_notify"
  output_path = "${path.module}/.build/switch_notify.zip"
}

resource "aws_cloudwatch_log_group" "switch_notify" {
  name              = "/aws/lambda/team05-prod-switch-notify"
  retention_in_days = 7
}

resource "aws_iam_role" "switch_notify" {
  name                 = "team05-prod-switch-notify-lambda"
  assume_role_policy   = data.aws_iam_policy_document.switch_trust.json
  permissions_boundary = "arn:aws:iam::${data.aws_caller_identity.current.account_id}:policy/<permissions_boundary>"
}

data "aws_iam_policy_document" "switch_notify" {
  statement {
    sid       = "ReadWebhook"
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [aws_secretsmanager_secret.slack_webhook.arn]
  }
  statement {
    sid       = "Logs"
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${aws_cloudwatch_log_group.switch_notify.arn}:*"]
  }
}

resource "aws_iam_role_policy" "switch_notify" {
  name   = "team05-prod-switch-notify-lambda"
  role   = aws_iam_role.switch_notify.id
  policy = data.aws_iam_policy_document.switch_notify.json
}

resource "aws_lambda_function" "switch_notify" {
  function_name    = "team05-prod-switch-notify"
  role             = aws_iam_role.switch_notify.arn
  runtime          = "python3.12"
  handler          = "index.handler"
  filename         = data.archive_file.switch_notify.output_path
  source_code_hash = data.archive_file.switch_notify.output_base64sha256
  timeout          = 10
  memory_size      = 128

  environment {
    variables = {
      WEBHOOK_SECRET_ID = aws_secretsmanager_secret.slack_webhook.name
    }
  }

  depends_on = [aws_cloudwatch_log_group.switch_notify, aws_iam_role_policy.switch_notify]
}

resource "aws_sns_topic_subscription" "switch_notify" {
  topic_arn = aws_sns_topic.switch_events.arn
  protocol  = "lambda"
  endpoint  = aws_lambda_function.switch_notify.arn
}

resource "aws_lambda_permission" "switch_notify_sns" {
  statement_id  = "AllowSnsSwitchEvents"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.switch_notify.function_name
  principal     = "sns.amazonaws.com"
  source_arn    = aws_sns_topic.switch_events.arn
}

# 알림 Lambda 자체 실패는 SNS 경로로 알릴 수 없음(자기 자신을 거침) -> 콘솔/로그에서 확인.
# SNS -> Lambda 는 비동기 호출이라 실패 시 Lambda 가 2회 재시도함

# ================= 운영 알람 (전환 Lambda 자체 감시) =================

# Lambda 실행 실패: 비동기 호출은 "접수"만 확인되므로 실행 실패(권한 오류, ALB API 오류 등)는 여기서 잡음
resource "aws_cloudwatch_metric_alarm" "switch_errors" {
  alarm_name          = "team05-prod-switch-errors"
  alarm_description   = "전환 Lambda 실행 실패. /aws/lambda/team05-prod-switch 로그 확인"
  namespace           = "AWS/Lambda"
  metric_name         = "Errors"
  dimensions          = { FunctionName = local.switch_name }
  statistic           = "Sum"
  period              = 60
  evaluation_periods  = 1
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = 1
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.switch_events.arn]
  ok_actions          = [aws_sns_topic.switch_events.arn]
}

# 감시 Pod 무응답: 마지막 신호(heartbeat 또는 failover) 후 5분 이상. 감시 Pod 가 죽으면 빠른 전환 경로가 없고 자동 복귀도 보류됨
# 지표는 Lambda 가 evaluate_failback(1분)마다 EMF 로 기록. 지표가 안 오면 Lambda 문제 -> switch_errors 쪽에서 봄
resource "aws_cloudwatch_metric_alarm" "switch_watcher_silent" {
  alarm_name          = "team05-prod-switch-watcher-silent"
  alarm_description   = "감시 Pod 신호 5분 이상 없음. kubectl -n nivilization get pod -l app=switch-watcher"
  namespace           = "team05/switch"
  metric_name         = "WatcherSilenceSec"
  dimensions          = { FunctionName = local.switch_name }
  statistic           = "Minimum"
  period              = 60
  evaluation_periods  = 3
  datapoints_to_alarm = 3
  comparison_operator = "GreaterThanThreshold"
  threshold           = 300
  treat_missing_data  = "missing"
  alarm_actions       = [aws_sns_topic.switch_events.arn]
  ok_actions          = [aws_sns_topic.switch_events.arn]
}

variable "switch_flap_alert_per_hour" {
  description = "최근 1시간 자동 복귀가 이 횟수 이상이면 Slack 알림 (알림만, 자동 전환은 계속)"
  type        = number
  default     = 5
}

# 반복 전환 (flapping) : 래치 기준을 넘나드는 원인이 남아 있음. 자동 복귀는 막지 않고 사람이 알아채게만 함.
resource "aws_cloudwatch_metric_alarm" "switch_flapping" {
  alarm_name          = "team05-prod-switch-flapping"
  alarm_description   = "최근 1시간 자동 복귀 ${var.switch_flap_alert_per_hour}회 이상. 온프레미스가 래치 기준을 넘나드는 원인 확인 (자동 전환은 계속)"
  namespace           = "team05/switch"
  metric_name         = "AutoFailbacksHour"
  dimensions          = { FunctionName = local.switch_name }
  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = 1
  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = var.switch_flap_alert_per_hour
  treat_missing_data  = "missing"
  alarm_actions       = [aws_sns_topic.switch_events.arn]
  ok_actions          = [aws_sns_topic.switch_events.arn]
}
 