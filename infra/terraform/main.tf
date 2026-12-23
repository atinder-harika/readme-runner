terraform {
  required_version = ">= 1.11"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.7"
    }
  }
  # shortcut: the state is a file on one computer. Move it to S3 when a second person or CI needs to apply.
}

provider "aws" {
  region = "us-east-2"
  default_tags {
    tags = { project = "readme-runner" }
  }
}

variable "run_servers" {
  description = "Creates everything that costs money: two servers, their public IPs and the database."
  type        = bool
  default     = false
}

variable "open_to_public" {
  description = "Lets anyone open the site. Keep it off until visitors have to log in."
  type        = bool
  default     = false
}

variable "worker_type" {
  description = "8 GB fits a run with three parts and a database. t3.small is cheaper, but only fits small repos."
  type        = string
  default     = "m7i-flex.large"
}

variable "domain" {
  type    = string
  default = "githubcheck.atinder.dev"
}

locals {
  servers = var.run_servers ? 1 : 0
}
