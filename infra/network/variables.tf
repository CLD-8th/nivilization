variable "region" {
  type    = string
  default = "ap-northeast-2"
}
variable "team_number" {
  type    = string
  default = "35"
}
variable "project" {
  type    = string
  default = "nivilization"
}
variable "environment" {
  type    = string
  default = "prod"
}
variable "owner" {
  type    = string
  default = "hdk24"
}
variable "enable_nat" {
  type        = bool
  description = "Enable NAT Gateway"
  default     = true
}