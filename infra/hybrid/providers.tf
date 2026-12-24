terraform {
  required_version = ">= 1.6"
  required_providers {
    aws = { source = "hashicorp/aws", version = "~> 6.59" }
  }
  backend "s3" {
    bucket       = "<tfstate_bucket>"
    key          = "hybrid/terraform.tfstate"
    region       = "ap-northeast-2"
    use_lockfile = true # S3 네이티브 락 (TF 1.10+, 이전 버전이면 dynamodb_table 사용)
  }
}
provider "aws" {
  region = var.region

  default_tags {
    tags = {
      Team        = var.team_number
      Project     = var.project
      Environment = var.environment
      Owner       = var.owner
      ManagedBy   = "terraform"
    }
  }
}
