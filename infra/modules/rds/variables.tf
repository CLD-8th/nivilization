variable "identifier" {
  type = string
}

variable "subnet_ids" {
  type = list(string)
}

variable "security_group_ids" {
  type = list(string)
}

variable "instance_class" {
  type = string
}

variable "allocated_storage" {
  type = number
}

variable "multi_az" {
  type = bool
}

variable "backup_retention_period" {
  type = number
}

variable "username" {
  type    = string
  default = "admin"
}

variable "password_wo" {
  type      = string
  sensitive = true
  ephemeral = true
}

variable "password_wo_version" {
  type = number
}