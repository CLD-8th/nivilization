# Cache Subnet Group
resource "aws_elasticache_subnet_group" "this" {
  name       = "${var.identifier}-subnets"
  subnet_ids = var.subnet_ids

  tags = {
    Name = "${var.identifier}-subnets"
  }
}

# Cache Parameter Group
resource "aws_elasticache_parameter_group" "this" {
  name   = "${var.identifier}-params"
  family = "valkey8"

  parameter {
    name  = "maxmemory-policy"
    value = "noeviction"
  }

  tags = {
    Name = "${var.identifier}-params"
  }
}

# ElastiCache Replication Group
resource "aws_elasticache_replication_group" "this" {
  replication_group_id = var.identifier
  description          = "Nivilization Valkey replication group"

  engine         = "valkey"
  engine_version = "8.0"
  node_type      = var.node_type
  port           = 6379

  num_cache_clusters         = var.num_cache_clusters
  multi_az_enabled           = var.multi_az
  automatic_failover_enabled = var.num_cache_clusters > 1

  subnet_group_name    = aws_elasticache_subnet_group.this.name
  parameter_group_name = aws_elasticache_parameter_group.this.name
  security_group_ids   = var.security_group_ids

  at_rest_encryption_enabled = true
  transit_encryption_enabled = true
  transit_encryption_mode    = "required"

  snapshot_retention_limit   = 1
  auto_minor_version_upgrade = false
  apply_immediately          = true

  tags = {
    Name = var.identifier
  }
}