resource "aws_route53_record" "alb" {
  zone_id = var.route53_zone_id
  name    = var.domain_name
  type    = "A"

  alias {
    name                   = aws_lb.hybrid.dns_name
    zone_id                = aws_lb.hybrid.zone_id
    evaluate_target_health = false
  }
}