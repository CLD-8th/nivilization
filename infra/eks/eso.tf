# ESO 권한 - EKS Pod Identity 방식

variable "eso_namespace" {
  type    = string
  default = "external-secrets"
}

variable "eso_service_account" {
  type    = string
  default = "external-secrets" # helm 릴리스 이름을 external-secrets 로 설치하면 SA 이름도 이것
}

data "aws_region" "current" {}

resource "aws_iam_role" "eso" {
  name                 = "${local.name_prefix}-eso-role"
  assume_role_policy   = data.aws_iam_policy_document.pod_identity_trust.json
  permissions_boundary = local.boundary_arn

  tags = {
    Name = "${local.name_prefix}-eso-role"
  }
}

data "aws_iam_policy_document" "eso_read" {
  statement {
    sid = "ReadTeam05ProdSecrets"
    actions = [
      "secretsmanager:GetSecretValue",
      "secretsmanager:DescribeSecret",
    ]
    # AWS가 이름 뒤에 붙이는 -XXXXXX 접미사 때문에 * 필요
    resources = [
      "arn:aws:secretsmanager:${data.aws_region.current.region}:${data.aws_caller_identity.current.account_id}:secret:team05/prod/*",
    ]
  }
}

resource "aws_iam_role_policy" "eso_read" {
  name   = "read-team05-prod-secrets"
  role   = aws_iam_role.eso.id
  policy = data.aws_iam_policy_document.eso_read.json
}

resource "aws_eks_pod_identity_association" "eso" {
  cluster_name    = module.eks.cluster_name
  namespace       = var.eso_namespace
  service_account = var.eso_service_account
  role_arn        = aws_iam_role.eso.arn
}

output "eso_role_arn" {
  value = aws_iam_role.eso.arn
}
