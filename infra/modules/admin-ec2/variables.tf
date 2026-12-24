variable "name" {
  type = string
}

variable "subnet_id" {
  type = string
}

variable "security_group_id" {
  type = string
}

variable "permissions_boundary_arn" {
  type = string
}

variable "instance_type" {
  type    = string
  default = "t3.medium"
}