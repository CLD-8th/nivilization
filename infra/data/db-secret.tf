
ephemeral "random_password" "db" {
  length           = 24
  override_special = "!-_=+" # RDS MySQL 비밀번호에 쓸 수 없는 문자(/ @ " 공백) 제외
}

resource "aws_secretsmanager_secret" "db" {
  name                    = "team05/prod/db"
  description             = "RDS MySQL master credentials (ESO가 읽음)"
  recovery_window_in_days = 0 # 매일 destroy 후 같은 이름으로 다시 만들 수 있게 즉시 삭제
}

resource "aws_secretsmanager_secret_version" "db" {
  secret_id = aws_secretsmanager_secret.db.id
  secret_string_wo = jsonencode({
    username = var.db_username
    password = ephemeral.random_password.db.result
  })
  # 비밀번호를 바꿀 때만 RDS의 password_wo_version과 같이 올린다
  secret_string_wo_version = var.db_password_version
}

variable "db_username" {
  type    = string
  default = "admin"
}

variable "db_password_version" {
  type        = number
  description = "비밀번호 교체 시 +1 (시크릿과 RDS에 함께 반영)"
  default     = 1
}

output "db_secret_name" {
  value = aws_secretsmanager_secret.db.name
}
