# Plans against a pretend AWS, so it needs no login and creates nothing.
mock_provider "aws" {
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{}" }
  }
}

run "nothing_that_costs_money_by_default" {
  command = plan
  assert {
    condition     = length(aws_instance.site) + length(aws_instance.worker) + length(aws_db_instance.main) == 0
    error_message = "Servers or a database would be created without run_servers"
  }
  assert {
    condition     = alltrue([for key in aws_ssm_parameter.key : key.tier == "Standard" && key.type == "SecureString"])
    error_message = "Keys must be encrypted and use the free tier of Parameter Store"
  }
}

run "closed_to_visitors_even_with_servers" {
  command = plan
  variables {
    run_servers = true
  }
  assert {
    condition     = length(aws_vpc_security_group_ingress_rule.visitors) == 0
    error_message = "The site would be open to everyone"
  }
  assert {
    condition     = !aws_db_instance.main[0].publicly_accessible && aws_db_instance.main[0].storage_encrypted
    error_message = "The database must be private and encrypted"
  }
  assert {
    condition     = local.can_read.worker == ["worker-token"]
    error_message = "The worker may only read its own token"
  }
}
