# 배포용 ECR 리포지토리
variable "ecr_apps" {
  type        = list(string)
  description = "ECR 리포지토리를 만들 앱 이름 목록"
  default     = ["nivilization"]
}

resource "aws_ecr_repository" "app" {
  for_each = toset(var.ecr_apps)

  name                 = "team05/${each.key}"
  image_tag_mutability = "MUTABLE"
  force_delete         = true # 매일 18:30 destroy 하므로 이미지가 남아 있어도 삭제되게

  image_scanning_configuration {
    scan_on_push = true
  }
}

# 비용 관리: 최근 이미지 10개만 유지
resource "aws_ecr_lifecycle_policy" "app" {
  for_each   = aws_ecr_repository.app
  repository = each.value.name

  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "keep last 10 images"
      selection = {
        tagStatus   = "any"
        countType   = "imageCountMoreThan"
        countNumber = 10
      }
      action = { type = "expire" }
    }]
  })
}

output "ecr_repository_urls" {
  value = { for k, r in aws_ecr_repository.app : k => r.repository_url }
}

import {
  for_each = toset(var.ecr_apps)
  to       = aws_ecr_repository.app[each.key]
  id       = "team05/${each.key}"
}
