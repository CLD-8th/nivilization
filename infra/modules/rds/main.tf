# DB Subnet Group
resource "aws_db_subnet_group" "this" {
  name       = "${var.identifier}-subnets"
  subnet_ids = var.subnet_ids

  tags = {
    Name = "${var.identifier}-subnets"
  }
}

# DB Parameter Group
resource "aws_db_parameter_group" "this" {
  name   = "${var.identifier}-params"
  family = "mysql8.4"

  parameter {
    name  = "require_secure_transport"
    value = "1"
  }

  tags = {
    Name = "${var.identifier}-params"
  }
}

# RDS Instance
resource "aws_db_instance" "this" {
  identifier = var.identifier

  engine         = "mysql"
  engine_version = "8.4"
  instance_class = var.instance_class

  allocated_storage = var.allocated_storage
  storage_type      = "gp3"
  storage_encrypted = true

  db_name             = "nivilization"
  username            = var.username
  password_wo         = var.password_wo
  password_wo_version = var.password_wo_version
  port                = 3306

  db_subnet_group_name   = aws_db_subnet_group.this.name
  vpc_security_group_ids = var.security_group_ids
  parameter_group_name   = aws_db_parameter_group.this.name

  publicly_accessible = false
  multi_az            = var.multi_az

  backup_retention_period    = var.backup_retention_period
  auto_minor_version_upgrade = false
  apply_immediately          = true

  skip_final_snapshot = true
  deletion_protection = false

  tags = {
    Name = var.identifier
  }
}