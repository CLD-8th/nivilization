# app 리포 GitHub Actions가 이미지를 ECR(team05/*)에 push할 때 쓰는 OIDC 역할.

# 머지 후 삭제 예정. planCI에 이미 있음.

variable "app_github_repo" {
  description = "app 리포 OIDC sub의 리포 부분. 이 조직은 owner@ownerId/repo@repoId 형식"
  type        = string
  default     = "<github_org>@320804158/project3-team05-nivilization-app@1471459406"
}

variable "app_push_branches" {
  description = "ECR push를 허용할 브랜치 (PR이나 다른 브랜치에서는 push 불가)"
  type        = list(string)
  default     = ["main"]
}

data "aws_iam_policy_document" "ecr_push_trust" {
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
    # 지정한 브랜치에 push된 워크플로만 허용
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values   = [for b in var.app_push_branches : "repo:${var.app_github_repo}:ref:refs/heads/${b}"]
    }
  }
}

resource "aws_iam_role" "gha_ecr_push" {
  name                 = "team05-prod-gha-ecr-push"
  assume_role_policy   = data.aws_iam_policy_document.ecr_push_trust.json
  permissions_boundary = "arn:aws:iam::${data.aws_caller_identity.current.account_id}:policy/<permissions_boundary>" # 룰북 필수
  max_session_duration = 3600
}

data "aws_iam_policy_document" "ecr_push" {
  # 로그인 토큰은 리소스 지정이 안 되는 API라 * 필요
  statement {
    sid       = "EcrLogin"
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"]
  }
  # push/pull은 ecr.tf에서 만든 team05/* 리포지토리로만 제한
  statement {
    sid = "PushTeamRepos"
    actions = [
      "ecr:BatchCheckLayerAvailability",
      "ecr:InitiateLayerUpload",
      "ecr:UploadLayerPart",
      "ecr:CompleteLayerUpload",
      "ecr:PutImage",
      "ecr:BatchGetImage",
      "ecr:GetDownloadUrlForLayer",
    ]
    resources = [for r in aws_ecr_repository.app : r.arn]
  }
}

resource "aws_iam_role_policy" "gha_ecr_push" {
  name   = "team05-prod-gha-ecr-push"
  role   = aws_iam_role.gha_ecr_push.id
  policy = data.aws_iam_policy_document.ecr_push.json
}

output "gha_ecr_push_role_arn" {
  value = aws_iam_role.gha_ecr_push.arn
}
