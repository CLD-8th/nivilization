# 화면(SPA 정적 파일)은 전환 가중치와 상관없이 항상 EKS 로
#  - 게임 경로 -> tg-game
#  - /* 가중치 (Lambda 가 onprem:eks 를 바꿈)
#  -> 50 번에 화면 경로를 먼저 잡아 EKS 로 보냄
# path-pattern 값은 규칙당 최대 5개
resource "aws_lb_listener_rule" "screen" {
  listener_arn = aws_lb_listener.https.arn
  priority     = 50

  condition {
    path_pattern {
      values = ["/", "/index.html", "/favicon.svg", "/assets/*"]
    }
  }

  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.eks.arn
  }
}
