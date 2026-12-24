# Network Remote State
data "terraform_remote_state" "network" {
  backend = "s3"

  config = {
    bucket = "<tfstate_bucket>"
    key    = "network/terraform.tfstate"
    region = var.region
  }
}

locals {
  name_prefix = "team05-${var.environment}"
  net         = data.terraform_remote_state.network.outputs
}

# RDS Module
module "rds" {
  source = "../modules/rds"

  identifier = "${local.name_prefix}-db"

  subnet_ids         = local.net.isolated_subnet_ids
  security_group_ids = [local.net.db_sg_id]

  instance_class          = var.db_instance_class
  allocated_storage       = var.db_allocated_storage
  multi_az                = var.db_multi_az
  backup_retention_period = var.db_backup_retention_period

  username            = var.db_username
  password_wo         = ephemeral.random_password.db.result
  password_wo_version = var.db_password_version
}

# ElastiCache Module
module "elasticache" {
  source = "../modules/elasticache"

  identifier = "${local.name_prefix}-cache"

  subnet_ids         = local.net.isolated_subnet_ids
  security_group_ids = [local.net.cache_sg_id]

  node_type          = var.cache_node_type
  num_cache_clusters = var.cache_num_clusters
  multi_az           = var.cache_multi_az
}