# ==================================================
# ALB Security Group
# ==================================================

resource "aws_security_group" "alb" {
  name        = "team05-prod-sg-alb"
  description = "Hybrid ALB security group"
  vpc_id      = local.net.vpc_id

  tags = {
    Name = "team05-prod-sg-alb"
  }
}

resource "aws_vpc_security_group_ingress_rule" "alb_https" {
  security_group_id = aws_security_group.alb.id
  description       = "HTTPS from internet"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = var.alb_ingress_cidr
}
resource "aws_vpc_security_group_ingress_rule" "alb_http" {
  security_group_id = aws_security_group.alb.id
  description       = "HTTP for HTTPS redirect"
  ip_protocol       = "tcp"
  from_port         = 80
  to_port           = 80
  cidr_ipv4         = var.alb_ingress_cidr
}
resource "aws_vpc_security_group_egress_rule" "alb_all" {
  security_group_id = aws_security_group.alb.id
  description       = "All outbound"
  ip_protocol       = "-1"
  cidr_ipv4         = "0.0.0.0/0"
}

# ALB -> EKS 파드(8080). 파드는 노드 SG(team05-prod-eks-node-*)를 씀
# 전제: eks 스택이 hybrid 보다 먼저 apply 됨
data "aws_security_group" "eks_node" {
  filter {
    name   = "tag:Name"
    values = ["team05-prod-eks-node"]
  }
}

resource "aws_vpc_security_group_ingress_rule" "alb_to_eks_pod" {
  security_group_id            = data.aws_security_group.eks_node.id
  referenced_security_group_id = aws_security_group.alb.id
  description                  = "ALB to EKS pods (tg-eks, tg-game)"
  ip_protocol                  = "tcp"
  from_port                    = var.app_port
  to_port                      = var.app_port
}

# ==================================================
# Application Load Balancer
# ==================================================

resource "aws_lb" "hybrid" {
  name               = "team05-prod-alb"
  internal           = false
  load_balancer_type = "application"

  subnets         = local.net.public_subnet_ids
  security_groups = [aws_security_group.alb.id]

  tags = {
    Name = "team05-prod-alb"
  }
}

# ==================================================
# Target Group A - On-premises General API
# ==================================================

resource "aws_lb_target_group" "onprem" {
  name        = "team05-prod-tg-onprem"
  port        = var.node_port
  protocol    = "HTTP"
  target_type = "ip"
  vpc_id      = local.net.vpc_id

  health_check {
    path                = var.health_path
    matcher             = "200"
    interval            = 15
    healthy_threshold   = 2
    unhealthy_threshold = 2
  }

  tags = {
    Name = "team05-prod-tg-onprem"
  }
}

resource "aws_lb_target_group_attachment" "onprem" {
  for_each = toset(var.onprem_target_ips)

  target_group_arn  = aws_lb_target_group.onprem.arn
  target_id         = each.value
  port              = var.node_port
  availability_zone = "all"
}

# ==================================================
# Target Group B - EKS General API
# ==================================================

resource "aws_lb_target_group" "eks" {
  name        = "team05-prod-tg-eks"
  port        = var.app_port
  protocol    = "HTTP"
  target_type = "ip"
  vpc_id      = local.net.vpc_id

  health_check {
    path                = var.health_path
    matcher             = "200"
    interval            = 15
    healthy_threshold   = 2
    unhealthy_threshold = 2
  }

  tags = {
    Name = "team05-prod-tg-eks"
  }
}

# ==================================================
# Target Group C - EKS Game API
# ==================================================

resource "aws_lb_target_group" "game" {
  name        = "team05-prod-tg-game"
  port        = var.app_port
  protocol    = "HTTP"
  target_type = "ip"
  vpc_id      = local.net.vpc_id

  health_check {
    path                = var.health_path
    matcher             = "200"
    interval            = 15
    healthy_threshold   = 2
    unhealthy_threshold = 2
  }

  tags = {
    Name = "team05-prod-tg-game"
  }
}
# HTTP → HTTPS redirect
resource "aws_lb_listener" "http_redirect" {
  load_balancer_arn = aws_lb.hybrid.arn
  port              = 80
  protocol          = "HTTP"

  default_action {
    type = "redirect"

    redirect {
      port        = "443"
      protocol    = "HTTPS"
      status_code = "HTTP_301"
    }
  }
}
# ==================================================
# HTTPS Listener
# ==================================================

resource "aws_lb_listener" "https" {
  load_balancer_arn = aws_lb.hybrid.arn
  port              = 443
  protocol          = "HTTPS"

  certificate_arn = var.acm_certificate_arn
  ssl_policy      = "ELBSecurityPolicy-TLS13-1-2-2021-06"

  default_action {
    type = "fixed-response"

    fixed_response {
      content_type = "text/plain"
      status_code  = "404"
    }
  }
}

# ==================================================
# Game API Listener Rule
# ==================================================

resource "aws_lb_listener_rule" "game" {
  for_each     = { for i, c in chunklist(var.game_api_paths, 5) : tostring(i) => c }
  listener_arn = aws_lb_listener.https.arn
  priority     = 10 + tonumber(each.key)

  condition {
    path_pattern {
      values = each.value
    }
  }

  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.game.arn
  }

  tags = {
    Name = "team05-prod-game-rule-${each.key}"
  }
}

# ==================================================
# General API Weighted Listener Rule
# ==================================================

resource "aws_lb_listener_rule" "weighted" {
  listener_arn = aws_lb_listener.https.arn
  priority     = 100

  condition {
    path_pattern {
      values = var.general_api_paths
    }
  }

  action {
    type = "forward"

    forward {
      target_group {
        arn    = aws_lb_target_group.onprem.arn
        weight = 100
      }

      target_group {
        arn    = aws_lb_target_group.eks.arn
        weight = 0
      }
    }
  }

  lifecycle {
    ignore_changes = [action]
  }

  tags = {
    Name = "team05-prod-weighted-rule"
  }
}