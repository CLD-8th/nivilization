resource "aws_security_group" "admin" {
  name        = "team05-prod-sg-admin"
  description = "Security group for admin EC2"
  vpc_id      = aws_vpc.this.id

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = {
    Name = "team05-prod-sg-admin"
  }
}
# RDS Security Group
resource "aws_security_group" "db" {
  name        = "team05-prod-sg-db"
  description = "RDS MySQL security group"
  vpc_id      = aws_vpc.this.id

  tags = {
    Name = "team05-prod-sg-db"
  }
}

# Admin EC2 -> RDS
# 관리용
resource "aws_vpc_security_group_ingress_rule" "db_from_admin" {
  security_group_id            = aws_security_group.db.id
  referenced_security_group_id = aws_security_group.admin.id

  description = "MySQL from Admin EC2"
  ip_protocol = "tcp"
  from_port   = 3306
  to_port     = 3306
}

# 온프레미스에서 RDS 접근
resource "aws_vpc_security_group_ingress_rule" "db_from_onprem" {
  security_group_id = aws_security_group.db.id

  description = "MySQL from onprem via WireGuard"
  cidr_ipv4   = "192.168.200.0/24"
  ip_protocol = "tcp"
  from_port   = 3306
  to_port     = 3306
}

# ElastiCache Security Group
resource "aws_security_group" "cache" {
  name        = "team05-prod-sg-cache"
  description = "ElastiCache security group"
  vpc_id      = aws_vpc.this.id

  tags = {
    Name = "team05-prod-sg-cache"
  }
}

#온프레미스 -> ElastiCache 접근
resource "aws_vpc_security_group_ingress_rule" "cache_from_onprem" {
  security_group_id = aws_security_group.cache.id

  description = "Valkey from on-premises"
  cidr_ipv4   = "192.168.200.0/24"
  ip_protocol = "tcp"
  from_port   = 6379
  to_port     = 6379
}