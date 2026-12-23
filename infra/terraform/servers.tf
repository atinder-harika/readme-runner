# Everything here costs money, and only exists when run_servers is true.

data "aws_ssm_parameter" "amazon_linux" {
  count = local.servers
  name  = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64"
}

ephemeral "random_password" "database" {
  length  = 32
  special = false
}

resource "aws_ssm_parameter" "database_password" {
  count            = local.servers
  name             = "/readme-runner/database-password"
  type             = "SecureString"
  tier             = "Standard"
  value_wo         = ephemeral.random_password.database.result
  value_wo_version = 1
}

resource "aws_db_subnet_group" "main" {
  count      = local.servers
  name       = "readme-runner"
  subnet_ids = [for subnet in aws_subnet.private : subnet.id]
}

resource "aws_db_instance" "main" {
  count                   = local.servers
  identifier              = "readme-runner"
  engine                  = "postgres"
  engine_version          = "18"
  instance_class          = "db.t4g.micro"
  allocated_storage       = 20
  storage_type            = "gp3"
  storage_encrypted       = true
  db_name                 = "readmerunner"
  username                = "readmerunner"
  password_wo             = ephemeral.random_password.database.result
  password_wo_version     = 1
  db_subnet_group_name    = aws_db_subnet_group.main[0].name
  vpc_security_group_ids  = [aws_security_group.database.id]
  publicly_accessible     = false
  backup_retention_period = 1
  # Deleting the servers also deletes all runs. Fine for a demo.
  skip_final_snapshot = true
}

resource "aws_instance" "site" {
  count                       = local.servers
  ami                         = data.aws_ssm_parameter.amazon_linux[0].insecure_value
  instance_type               = "t3.small"
  subnet_id                   = aws_subnet.public.id
  associate_public_ip_address = true
  vpc_security_group_ids      = [aws_security_group.site.id]
  iam_instance_profile        = aws_iam_instance_profile.server["site"].name
  user_data_replace_on_change = true
  user_data = templatefile("site.sh", {
    database = aws_db_instance.main[0].address
    domain   = var.domain
  })
  root_block_device {
    volume_size = 20
    volume_type = "gp3"
    encrypted   = true
  }
  metadata_options {
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }
  # Slows down instead of costing extra when it's busy for long.
  credit_specification {
    cpu_credits = "standard"
  }
  # A newer Amazon Linux shouldn't replace a running server.
  lifecycle {
    ignore_changes = [ami]
  }
  depends_on = [aws_ssm_parameter.database_password]
  tags       = { Name = "readme-runner-site" }
}

resource "aws_instance" "worker" {
  count                       = local.servers
  ami                         = data.aws_ssm_parameter.amazon_linux[0].insecure_value
  instance_type               = var.worker_type
  subnet_id                   = aws_subnet.public.id
  associate_public_ip_address = true
  vpc_security_group_ids      = [aws_security_group.worker.id]
  iam_instance_profile        = aws_iam_instance_profile.server["worker"].name
  user_data_replace_on_change = true
  user_data                   = templatefile("worker.sh", { site = aws_instance.site[0].private_ip })
  root_block_device {
    volume_size = 60
    volume_type = "gp3"
    encrypted   = true
  }
  # A hop limit of 1 keeps containers away from the server's AWS login.
  metadata_options {
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }
  lifecycle {
    ignore_changes = [ami]
  }
  tags = { Name = "readme-runner-worker" }
}

output "site_ip" {
  description = "Point the domain here."
  value       = one(aws_instance.site[*].public_ip)
}

output "site_id" {
  description = "For opening the site through AWS while it's closed to the public."
  value       = one(aws_instance.site[*].id)
}
