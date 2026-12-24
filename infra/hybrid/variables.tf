variable "onprem_public_ip" { type = string } # 공유기 공인 IP (예: <public_ip>/32)

variable "wg_port" {
  type    = number
  default = 51820
}

# ---------- ALB ----------

variable "alb_ingress_cidr" {
  type        = string
  default     = "0.0.0.0/0"
  description = "ALB ingress CIDR"
}

variable "acm_certificate_arn" {
  type        = string
  description = "ACM certificate ARN"
}

# ---------- Target Group ----------

variable "onprem_target_ips" {
  type        = list(string)
  description = "On-premises worker WireGuard IPs"
}

variable "node_port" {
  type        = number
  default     = 30080
  description = "On-premises Service NodePort"
}

variable "app_port" {
  type        = number
  default     = 8080
  description = "EKS Pod container port"
}

variable "health_path" {
  type        = string
  default     = "/actuator/health/readiness"
  description = "Target Group health check path"
}

# ---------- Listener Rule ----------

variable "game_api_paths" {
  type        = list(string)
  description = "Game API path patterns"
}

variable "general_api_paths" {
  type        = list(string)
  description = "General API path patterns"
}

# ---------- Route 53 ----------

variable "route53_zone_id" {
  type        = string
  description = "Existing Route 53 hosted zone ID"
}

variable "domain_name" {
  type        = string
  description = "Service domain name"
}

variable "eks_private_cidrs" {
  description = "EKS private subnet CIDR blocks"
  type        = list(string)
}