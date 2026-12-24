output "cluster_name" {
  value = module.eks.cluster_name
}

output "cluster_endpoint" {
  value = module.eks.cluster_endpoint
}

output "cluster_security_group_id" {
  value = module.eks.cluster_security_group_id
}

output "node_security_group_id" {
  value = module.eks.node_security_group_id
}

output "admin_instance_id" {
  value = module.admin_ec2.instance_id
}

output "admin_role_arn" {
  value = module.admin_ec2.role_arn
}