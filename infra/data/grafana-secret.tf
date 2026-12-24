ephemeral "random_password" "grafana" {
  length           = 32
  override_special = "!-_=+"
}

resource "aws_secretsmanager_secret" "grafana" {
  name                    = "team05/prod/grafana-admin"
  description             = "Grafana administrator credentials for team05 EKS"
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "grafana" {
  secret_id = aws_secretsmanager_secret.grafana.id

  secret_string_wo = jsonencode({
    username = "admin"
    password = ephemeral.random_password.grafana.result
  })

  secret_string_wo_version = 1
}