terraform {
  required_providers {
    aws = { source = "hashicorp/aws", version = "~> 6.59" }
  }
}
provider "aws" {
  region = "ap-northeast-2"
  default_tags {
    tags = {
      Team        = "35"
      Project     = "nivilization"
      Environment = "prod"
      Owner       = "hdk24"
      ManagedBy   = "terraform"
    }
  }
}
data "aws_caller_identity" "me" {}

resource "aws_s3_bucket" "tfstate" {
  bucket = "<tfstate_bucket>"
}
resource "aws_s3_bucket_versioning" "tfstate" {
  bucket = aws_s3_bucket.tfstate.id
  versioning_configuration { status = "Enabled" }
}
resource "aws_s3_bucket_public_access_block" "tfstate" {
  bucket                  = aws_s3_bucket.tfstate.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# WG Hub EC2용 SSM 역할
resource "aws_iam_role" "wg_hub" {
  name                 = "team05-prod-wg-hub-role"
  permissions_boundary = "arn:aws:iam::${data.aws_caller_identity.me.account_id}:policy/<permissions_boundary>"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "ec2.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}
resource "aws_iam_role_policy_attachment" "wg_hub_ssm" {
  role       = aws_iam_role.wg_hub.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}
resource "aws_iam_instance_profile" "wg_hub" {
  name = "team05-prod-wg-hub-profile"
  role = aws_iam_role.wg_hub.name
}

output "tfstate_bucket" { value = aws_s3_bucket.tfstate.bucket }
output "wg_hub_profile_name" { value = aws_iam_instance_profile.wg_hub.name }
