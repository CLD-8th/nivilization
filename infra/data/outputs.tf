output "rds_identifier" {
  description = "RDS instance identifier"
  value       = module.rds.identifier
}

output "rds_endpoint" {
  description = "RDS hostname"
  value       = module.rds.endpoint
}

output "rds_port" {
  description = "RDS port"
  value       = module.rds.port
}

output "rds_db_name" {
  description = "Database name"
  value       = module.rds.db_name
}

output "rds_arn" {
  description = "RDS instance ARN"
  value       = module.rds.arn
}


# ElastiCache Outputs
output "cache_identifier" {
  description = "ElastiCache replication group identifier"
  value       = module.elasticache.identifier
}

output "cache_primary_endpoint" {
  description = "ElastiCache primary endpoint"
  value       = module.elasticache.primary_endpoint
}

output "cache_reader_endpoint" {
  description = "ElastiCache reader endpoint"
  value       = module.elasticache.reader_endpoint
}

output "cache_port" {
  description = "ElastiCache port"
  value       = module.elasticache.port
}

output "cache_arn" {
  description = "ElastiCache replication group ARN"
  value       = module.elasticache.arn
}