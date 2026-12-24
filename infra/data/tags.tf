locals {
  common_tags = {
    Team        = var.team_number
    Project     = var.project
    Environment = var.environment
    Owner       = var.owner
    ManagedBy   = "terraform"
  }
}