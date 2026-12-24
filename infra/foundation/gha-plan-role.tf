# plan 역할
# AWS 리소스 변경 X
variable "github_repo" {
  description = "OIDC 토큰 sub의 리포 부분. 이 조직은 ID가 붙은 형식(owner@ownerId/repo@repoId)을 쓴다"
  type        = string
  default     = "<github_org>@320804158/project3-team05-nivilization-infra@1471470182"

}

variable "tfstate_bucket" {
  description = "state 버킷 이름 (team05-tfstate-YYYYMMDD)"
  type        = string
  default     = "<tfstate_bucket>"
}

variable "aws_region" {
  description = "state 버킷 리전 (KMS ViaService 조건용)"
  type        = string
  default     = "ap-northeast-2"
}

variable "state_keys" {
  description = "plan CI가 읽을 root(스택)별 state key. 각 스택 backend \"s3\"의 key 값과 같아야 한다"
  type        = list(string)
  default = [
    "network/terraform.tfstate",
    "foundation/terraform.tfstate",
    "data/terraform.tfstate",
    "eks/terraform.tfstate",
    "hybrid/terraform.tfstate",
  ]
}

variable "plan_readable_s3_objects" {
  description = "state 말고 plan이 읽어야 하는 S3 객체 ARN (예: data \"aws_s3_object\"로 읽는 설정 파일). 와일드카드 가능"
  type        = list(string)
  default     = []
}

variable "plan_uses_lock" {
  description = "plan에서 state 잠금을 쓰면 true (S3 use_lockfile의 .tflock 쓰기 허용)"
  type        = bool
  default     = true #true -> .tflock 파일 생성
}

variable "state_kms_key_arn" {
  description = "state 버킷이 SSE-KMS면 그 KMS 키 ARN. SSE-S3(AES256)면 null로 둔다"
  type        = string
  default     = null
}

variable "state_extra_list_prefixes" {
  description = "backend가 ListBucket에 쓰는 추가 prefix. S3 backend는 workspace 목록을 workspace_key_prefix(기본 env:)로 조회한다. 첫 plan의 CloudTrail ListObjects 요청을 보고 맞춘다"
  type        = list(string)
  default     = ["env:/"]
}

data "aws_caller_identity" "current" {}

data "aws_iam_openid_connect_provider" "github" {
  url = "https://token.actions.githubusercontent.com"
}

data "aws_iam_policy_document" "plan_trust" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]

    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }

    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:aud"
      values   = ["sts.amazonaws.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:${var.github_repo}:pull_request"]
    }
  }
}

resource "aws_iam_role" "gha_plan" {
  name                 = "team05-prod-gha-plan"
  assume_role_policy   = data.aws_iam_policy_document.plan_trust.json
  permissions_boundary = "arn:aws:iam::${data.aws_caller_identity.current.account_id}:policy/<permissions_boundary>"
  max_session_duration = 3600
}

# 리소스 조회(refresh)용 
# 설정이 아닌 "데이터"를 꺼내는 읽기는 아래 plan_deny_sensitive에서 명시적으로 막는다.
resource "aws_iam_role_policy_attachment" "gha_plan_readonly" {
  role       = aws_iam_role.gha_plan.name
  policy_arn = "arn:aws:iam::aws:policy/ReadOnlyAccess"
}

data "aws_iam_policy_document" "plan_deny_sensitive" {
  # plan 대상 state 파일, 그 잠금 파일, plan_readable_s3_objects에 적은 객체만 읽을 수 있다.
  statement {
    sid     = "DenyObjectReadExceptState"
    effect  = "Deny"
    actions = ["s3:GetObject", "s3:GetObjectVersion", "s3:GetObjectAttributes"]
    not_resources = concat(local.state_object_arns, local.lock_object_arns, var.plan_readable_s3_objects
    )
  }

  # 시크릿과 파라미터 값
  statement {
    sid    = "DenySecretValues"
    effect = "Deny"
    actions = [
      "secretsmanager:GetSecretValue",
      "secretsmanager:BatchGetSecretValue",
      "ssm:GetParameter",
      "ssm:GetParameters",
      "ssm:GetParametersByPath",
      "ssm:GetParameterHistory",
      "ec2:GetPasswordData",
    ]
    not_resources = [
      "arn:aws:ssm:${var.aws_region}::parameter/aws/service/ami-amazon-linux-latest/*"
    ]
  }

  # 복호화: S3를 거친 state 읽기(SSE-KMS)만 허용하고 직접 복호화는 막는다.(SSE-KMS state 허용은 plan_state에 있음.)
  statement {
    sid       = "DenyDirectDecrypt"
    effect    = "Deny"
    actions   = ["kms:Decrypt"]
    resources = ["*"]
    condition {
      test     = "StringNotEquals"
      variable = "kms:ViaService"
      values   = ["s3.${var.aws_region}.amazonaws.com"]
    }
  }

  # 테이블 데이터, 로그 내용, 컨테이너 이미지 내려받기
  statement {
    sid    = "DenyDataPlaneReads"
    effect = "Deny"
    actions = [
      "dynamodb:GetItem",
      "dynamodb:BatchGetItem",
      "dynamodb:Query",
      "dynamodb:Scan",
      "rds:DownloadDBLogFilePortion",
      "rds:DownloadCompleteDBLogFile",
      "logs:GetLogEvents",
      "logs:FilterLogEvents",
      "logs:StartQuery",
      "logs:GetQueryResults",
      "ecr:BatchGetImage",
      "ecr:GetDownloadUrlForLayer",
    ]
    resources = ["*"]
  }
}

resource "aws_iam_role_policy" "gha_plan_deny_sensitive" {
  name   = "team05-prod-gha-plan-deny-sensitive"
  role   = aws_iam_role.gha_plan.id
  policy = data.aws_iam_policy_document.plan_deny_sensitive.json
}

# state: plan 대상 root의 state 파일만 읽고, 잠금을 쓸 때는 그 state의 .tflock만 쓰고 지운다.
locals {
  state_object_arns = [for k in var.state_keys : "arn:aws:s3:::${var.tfstate_bucket}/${k}"]
  lock_object_arns  = var.plan_uses_lock ? [for k in var.state_keys : "arn:aws:s3:::${var.tfstate_bucket}/${k}.tflock"] : []
  # ListBucket에서 허용할 prefix: state key, (잠금 시) .tflock key, workspace 목록 조회 prefix
  state_list_prefixes = concat(
    var.state_keys,
    var.plan_uses_lock ? [for k in var.state_keys : "${k}.tflock"] : [],
    var.state_extra_list_prefixes,
  )
}

# Terrafrom state를 관리하기 위한 S3 권한
data "aws_iam_policy_document" "plan_state" {
  statement {
    sid       = "ListStateBucket"
    actions   = ["s3:ListBucket"]
    resources = ["arn:aws:s3:::${var.tfstate_bucket}"]
    condition {
      test     = "StringEquals"
      variable = "s3:prefix"
      values   = local.state_list_prefixes
    }
  }
  statement {
    sid       = "ReadState"
    actions   = ["s3:GetObject"]
    resources = local.state_object_arns
  }
  statement {
    sid       = "DenyOtherStateListing"
    effect    = "Deny"
    actions   = ["s3:ListBucket"]
    resources = ["arn:aws:s3:::${var.tfstate_bucket}"]
    condition {
      test     = "StringNotEquals"
      variable = "s3:prefix"
      values   = local.state_list_prefixes
    }
  }
  # SSE-KMS state 읽기와 잠금 파일 쓰기. S3를 거칠 때만 허용.
  # KMS 키 정책, <permissions_boundary>도 허용해야 실제 동작.
  dynamic "statement" {
    for_each = var.state_kms_key_arn == null ? [] : [1]
    content {
      sid       = "StateKmsViaS3"
      actions   = var.plan_uses_lock ? ["kms:Decrypt", "kms:GenerateDataKey"] : ["kms:Decrypt"]
      resources = [var.state_kms_key_arn]
      condition {
        test     = "StringEquals"
        variable = "kms:ViaService"
        values   = ["s3.${var.aws_region}.amazonaws.com"]
      }
      # S3 암호화 컨텍스트: S3 Bucket Key를 쓰면 버킷 ARN, 아니면 객체 ARN이 들어온다.
      condition {
        test     = "StringLike"
        variable = "kms:EncryptionContext:aws:s3:arn"
        values = [
          "arn:aws:s3:::${var.tfstate_bucket}",
          "arn:aws:s3:::${var.tfstate_bucket}/*",
        ]
      }
    }
  }
  dynamic "statement" {
    for_each = var.plan_uses_lock ? [1] : []
    content {
      sid       = "LockFilesOnly"
      actions   = ["s3:GetObject", "s3:PutObject", "s3:DeleteObject"]
      resources = local.lock_object_arns
    }
  }
}

resource "aws_iam_role_policy" "gha_plan_state" {
  name   = "team05-prod-gha-plan-state"
  role   = aws_iam_role.gha_plan.id
  policy = data.aws_iam_policy_document.plan_state.json
}
