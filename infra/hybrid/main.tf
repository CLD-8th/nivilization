resource "aws_security_group" "wg_hub" {
  name   = "team05-prod-sg-wg-hub"
  vpc_id = local.net.vpc_id

  ingress {
    description = "WireGuard from on-prem"
    from_port   = var.wg_port
    to_port     = var.wg_port
    protocol    = "udp"
    cidr_blocks = [var.onprem_public_ip]
  }
  ingress {
    description     = "NodePort from ALB"
    from_port       = var.node_port
    to_port         = var.node_port
    protocol        = "tcp"
    security_groups = [aws_security_group.alb.id]
  }
  ingress {
    description = "NodePort from EKS"
    from_port   = var.node_port
    to_port     = var.node_port
    protocol    = "tcp"
    cidr_blocks = var.eks_private_cidrs
  }
  ingress {
    description = "Prometheus from EKS"
    from_port   = 19090
    to_port     = 19090
    protocol    = "tcp"
    cidr_blocks = var.eks_private_cidrs
  }
  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
  tags = { Name = "team05-prod-sg-wg-hub" }
}

resource "aws_instance" "wg_hub" {
  ami                    = data.aws_ami.ubuntu.id
  instance_type          = "t3.micro"
  subnet_id              = local.net.public_subnet_a
  vpc_security_group_ids = [aws_security_group.wg_hub.id]
  iam_instance_profile   = "team05-prod-wg-hub-profile"
  source_dest_check      = false
  lifecycle {
    ignore_changes = [ami]
  }
  user_data = <<-UD
    #!/bin/bash
    apt-get update -y && apt-get install -y wireguard
    echo 'net.ipv4.ip_forward=1' > /etc/sysctl.d/99-wg.conf
    sysctl --system
  UD
  tags      = { Name = "team05-prod-wg-hub" }
}

resource "aws_eip" "wg_hub" {
  instance = aws_instance.wg_hub.id
  domain   = "vpc"
  tags     = { Name = "team05-prod-eip-wg-hub" }
}

resource "aws_route" "public_to_wg" {
  route_table_id         = local.net.rt_public_id
  destination_cidr_block = "192.168.200.0/24"
  network_interface_id   = aws_instance.wg_hub.primary_network_interface_id
}
resource "aws_route" "private_to_wg" {
  route_table_id         = local.net.rt_private_id
  destination_cidr_block = "192.168.200.0/24"
  network_interface_id   = aws_instance.wg_hub.primary_network_interface_id
}

resource "aws_route" "isolated_to_wg" {
  route_table_id         = local.net.rt_isolated_id
  destination_cidr_block = "192.168.200.0/24"
  network_interface_id   = aws_instance.wg_hub.primary_network_interface_id
}