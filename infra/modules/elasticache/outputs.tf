output "identifier" {
  description = "ElastiCache replication group identifier"
  value       = aws_elasticache_replication_group.this.id
}

output "primary_endpoint" {
  description = "ElastiCache primary endpoint"
  value       = aws_elasticache_replication_group.this.primary_endpoint_address
}

output "reader_endpoint" {
  description = "ElastiCache reader endpoint"
  value       = aws_elasticache_replication_group.this.reader_endpoint_address
}

output "port" {
  description = "ElastiCache port"
  value       = aws_elasticache_replication_group.this.port
}

output "arn" {
  description = "ElastiCache replication group ARN"
  value       = aws_elasticache_replication_group.this.arn
}