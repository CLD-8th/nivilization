data "aws_caller_identity" "current" {}

data "aws_iam_policy" "alb_controller" {
  name = "AWSLoadBalancerControllerIAMPolicy"
}
data "terraform_remote_state" "network" {
  backend = "s3"

  config = {
    bucket = "<tfstate_bucket>"
    key    = "network/terraform.tfstate"
    region = var.region
  }
}

locals {
  net          = data.terraform_remote_state.network.outputs
  name_prefix  = "team05-prod"
  cluster_name = "${local.name_prefix}-eks"
  boundary_arn = "arn:aws:iam::${data.aws_caller_identity.current.account_id}:policy/<permissions_boundary>"

  tags = {
    Owner       = var.owner
    Team        = var.team_number
    Environment = var.environment
    Project     = var.project
    ManagedBy   = "terraform"
  }
}