module "admin_ec2" {
  source = "../modules/admin-ec2"

  name                     = "${local.name_prefix}-admin"
  subnet_id                = local.net.private_subnet_ids[0]
  security_group_id        = local.net.admin_sg_id
  permissions_boundary_arn = local.boundary_arn
}