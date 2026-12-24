# RDS access from EKS
resource "aws_vpc_security_group_ingress_rule" "db_from_eks" {
  security_group_id            = local.net.db_sg_id
  referenced_security_group_id = module.eks.node_security_group_id

  description = "MySQL from EKS nodes"
  ip_protocol = "tcp"
  from_port   = 3306
  to_port     = 3306
}

# ElastiCache access from EKS
resource "aws_vpc_security_group_ingress_rule" "cache_from_eks" {
  security_group_id            = local.net.cache_sg_id
  referenced_security_group_id = module.eks.node_security_group_id

  description = "Valkey from EKS nodes"
  ip_protocol = "tcp"
  from_port   = 6379
  to_port     = 6379
}