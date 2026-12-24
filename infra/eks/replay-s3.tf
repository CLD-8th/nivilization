# 리플레이 기록 파일 보관소와, 서버 Pod가 그 파일을 올리고 내려받을 권한
# 파일은 서버가 판 종료 때 만들어 올리고(PutObject), 내려받기는 서버가 만든 임시 주소(GetObject 서명)로 한다.

variable "replay_bucket_name" {
  description = "리플레이 기록 파일 버킷 이름(전 세계에서 유일해야 함)"
  type        = string
  default     = "<s3_bucket>"
}

variable "replay_retention_days" {
  description = "기록 파일 보관 일수. 지나면 S3가 자동으로 지운다"
  type        = number
  default     = 30
}

variable "app_service_account" {
  description = "서버 Pod의 서비스 어카운트. 매니페스트(overlays/eks)의 ServiceAccount 이름과 같아야 한다"
  type        = string
  default     = "nivilization-server"
}

resource "aws_s3_bucket" "replay" {
  bucket = var.replay_bucket_name

  # 기록이 든 버킷을 terraform destroy가 실수로 지우지 못하게 한다(비어 있지 않으면 삭제 실패)
  force_destroy = false

  tags = {
    Name = var.replay_bucket_name
  }
}

# 외부 공개를 전부 막는다. 내려받기는 서명된 임시 주소로만 한다
resource "aws_s3_bucket_public_access_block" "replay" {
  bucket                  = aws_s3_bucket.replay.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "replay" {
  bucket = aws_s3_bucket.replay.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

# 오래된 기록 파일을 자동으로 지운다(서버는 최근 기록만 보관한다는 설계)
resource "aws_s3_bucket_lifecycle_configuration" "replay" {
  bucket = aws_s3_bucket.replay.id

  rule {
    id     = "expire-replay-files"
    status = "Enabled"

    filter {
      prefix = "replays/"
    }

    expiration {
      days = var.replay_retention_days
    }

    abort_incomplete_multipart_upload {
      days_after_initiation = 1
    }
  }
}

# TLS가 아닌 접근을 거부한다
data "aws_iam_policy_document" "replay_bucket" {
  statement {
    sid       = "DenyInsecureTransport"
    effect    = "Deny"
    actions   = ["s3:*"]
    resources = [aws_s3_bucket.replay.arn, "${aws_s3_bucket.replay.arn}/*"]

    principals {
      type        = "*"
      identifiers = ["*"]
    }

    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }
}

resource "aws_s3_bucket_policy" "replay" {
  bucket = aws_s3_bucket.replay.id
  policy = data.aws_iam_policy_document.replay_bucket.json

  depends_on = [aws_s3_bucket_public_access_block.replay]
}

# 서버 Pod 권한: 이 버킷의 replays/ 아래 파일만 올리고 읽는다(목록, 삭제, 다른 버킷은 불가)
data "aws_iam_policy_document" "app_replay" {
  statement {
    sid       = "ReplayFiles"
    actions   = ["s3:PutObject", "s3:GetObject"]
    resources = ["${aws_s3_bucket.replay.arn}/replays/*"]
  }
}

resource "aws_iam_role" "app" {
  name                 = "${local.name_prefix}-pod-nivilization-server"
  assume_role_policy   = data.aws_iam_policy_document.pod_identity_trust.json
  permissions_boundary = local.boundary_arn

  tags = {
    Name = "${local.name_prefix}-pod-nivilization-server"
  }
}

resource "aws_iam_role_policy" "app_replay" {
  name   = "${local.name_prefix}-pod-nivilization-server-replay"
  role   = aws_iam_role.app.id
  policy = data.aws_iam_policy_document.app_replay.json
}

resource "aws_eks_pod_identity_association" "app" {
  cluster_name    = module.eks.cluster_name
  namespace       = "nivilization"
  service_account = var.app_service_account
  role_arn        = aws_iam_role.app.arn
}

output "replay_bucket_name" {
  description = "리플레이 기록 파일 버킷. 매니페스트의 APP_REPLAY_BUCKET에 넣는다"
  value       = aws_s3_bucket.replay.bucket
}
