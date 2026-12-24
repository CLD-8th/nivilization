# Common Variables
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
  default = "hsh21"
}

# RDS Variables
variable "db_instance_class" {
  type    = string
  default = "db.t4g.micro"
}

variable "db_allocated_storage" {
  type    = number
  default = 20
}

variable "db_multi_az" {
  type    = bool
  default = false
}

variable "db_backup_retention_period" {
  type    = number
  default = 1
}

# ElastiCache Variables
variable "cache_node_type" {
  type    = string
  default = "cache.t4g.micro"
}

variable "cache_num_clusters" {
  type    = number
  default = 1 # single AZ
}

variable "cache_multi_az" {
  type    = bool
  default = false # single AZ
}