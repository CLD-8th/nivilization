output "vpc_id" { value = aws_vpc.this.id }
output "public_subnet_a" { value = aws_subnet.public_a.id }
output "private_subnet_a" { value = aws_subnet.private_a.id }
output "rt_public_id" { value = aws_route_table.public.id }
output "rt_private_id" { value = aws_route_table.private.id }
output "rt_isolated_id" { value = aws_route_table.isolated.id }
output "public_subnet_ids" {
  value = [
    aws_subnet.public_a.id,
    aws_subnet.public_c.id
  ]
}
output "private_subnet_ids" {
  value = [
    aws_subnet.private_a.id,
    aws_subnet.private_c.id
  ]
}

output "isolated_subnet_ids" {
  value = [
    aws_subnet.isolated_a.id,
    aws_subnet.isolated_c.id
  ]
}

output "admin_sg_id" {
  value = aws_security_group.admin.id
}
output "nat_enabled" {
  description = "NAT Gateway 활성화 여부"
  value       = var.enable_nat
}

output "db_sg_id" {
  description = "RDS security group ID"
  value       = aws_security_group.db.id
}

output "cache_sg_id" {
  description = "ElastiCache security group ID"
  value       = aws_security_group.cache.id
}