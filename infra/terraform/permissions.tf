# Each server has its own role, so a worker that gets taken over can't read the site's keys.
locals {
  can_read = {
    site = ["worker-token", "github-token", "gemini-api-key", "github-client-id", "github-client-secret",
    "database-password"]
    worker = ["worker-token"]
  }
}

data "aws_iam_policy_document" "ec2_only" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "server" {
  for_each           = local.can_read
  name               = "readme-runner-${each.key}"
  assume_role_policy = data.aws_iam_policy_document.ec2_only.json
}

resource "aws_iam_instance_profile" "server" {
  for_each = local.can_read
  name     = "readme-runner-${each.key}"
  role     = aws_iam_role.server[each.key].name
}

data "aws_iam_policy_document" "server" {
  for_each = local.can_read
  statement {
    sid       = "ReadOwnKeys"
    actions   = ["ssm:GetParameter"]
    resources = [for name in each.value : "arn:aws:ssm:us-east-2:*:parameter/readme-runner/${name}"]
  }
  # A terminal on the server through AWS, so no SSH port is open.
  # AWS's ready-made policy for this (AmazonSSMManagedInstanceCore) also allows reading every parameter.
  statement {
    sid = "SessionManager"
    actions = [
      "ssm:UpdateInstanceInformation",
      "ssmmessages:CreateControlChannel",
      "ssmmessages:CreateDataChannel",
      "ssmmessages:OpenControlChannel",
      "ssmmessages:OpenDataChannel",
    ]
    resources = ["*"]
  }
}

resource "aws_iam_role_policy" "server" {
  for_each = local.can_read
  name     = "readme-runner-${each.key}"
  role     = aws_iam_role.server[each.key].id
  policy   = data.aws_iam_policy_document.server[each.key].json
}
