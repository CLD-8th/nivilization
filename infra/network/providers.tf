terraform {
  required_version = ">= 1.6"
  required_providers {
    aws = { source = "hashicorp/aws", version = "~> 6.59" }
  }
  backend "s3" {
    bucket       = "<tfstate_bucket>"
    key          = "network/terraform.tfstate"
    region       = "ap-northeast-2"
    use_lockfile = true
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
