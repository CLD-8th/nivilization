output "wg_hub_public_ip" { value = aws_eip.wg_hub.public_ip }
output "wg_hub_private_ip" { value = aws_instance.wg_hub.private_ip }
# ---------- ALB Outputs ----------

output "alb_dns_name" {
  value = aws_lb.hybrid.dns_name
}

output "alb_zone_id" {
  value = aws_lb.hybrid.zone_id
}

output "alb_security_group_id" {
  value = aws_security_group.alb.id
}

# ---------- Target Group Outputs ----------

output "tg_onprem_arn" {
  value = aws_lb_target_group.onprem.arn
}

output "tg_eks_arn" {
  value = aws_lb_target_group.eks.arn
}

output "tg_game_arn" {
  value = aws_lb_target_group.game.arn
}

# ---------- Listener Rule Outputs ----------

output "weighted_rule_arn" {
  value = aws_lb_listener_rule.weighted.arn
}