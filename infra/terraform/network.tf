resource "aws_vpc" "main" {
  cidr_block           = "10.0.0.0/16"
  enable_dns_hostnames = true
  tags                 = { Name = "readme-runner" }
}

resource "aws_internet_gateway" "main" {
  vpc_id = aws_vpc.main.id
  tags   = { Name = "readme-runner" }
}

# The servers. No NAT gateway ($33 a month): they get public IPs, and the firewall lets nobody in.
resource "aws_subnet" "public" {
  vpc_id            = aws_vpc.main.id
  cidr_block        = "10.0.0.0/24"
  availability_zone = "us-east-2a"
  tags              = { Name = "readme-runner-public" }
}

# The database. RDS needs two zones, even for one server.
resource "aws_subnet" "private" {
  for_each          = { "us-east-2a" = "10.0.10.0/24", "us-east-2b" = "10.0.11.0/24" }
  vpc_id            = aws_vpc.main.id
  cidr_block        = each.value
  availability_zone = each.key
  tags              = { Name = "readme-runner-private-${each.key}" }
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.main.id
  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.main.id
  }
  tags = { Name = "readme-runner-public" }
}

resource "aws_route_table_association" "public" {
  subnet_id      = aws_subnet.public.id
  route_table_id = aws_route_table.public.id
}

# --- Firewalls. Nothing is allowed unless a rule below says so. ---

resource "aws_security_group" "site" {
  name        = "readme-runner-site"
  description = "The website"
  vpc_id      = aws_vpc.main.id
}

resource "aws_security_group" "worker" {
  name        = "readme-runner-worker"
  description = "Runs code from strangers, so nobody can connect to it"
  vpc_id      = aws_vpc.main.id
}

resource "aws_security_group" "database" {
  name        = "readme-runner-database"
  description = "PostgreSQL, for the site only"
  vpc_id      = aws_vpc.main.id
}

resource "aws_vpc_security_group_ingress_rule" "visitors" {
  for_each          = var.open_to_public ? toset(["80", "443"]) : []
  security_group_id = aws_security_group.site.id
  description       = "Visitors"
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "tcp"
  from_port         = each.value
  to_port           = each.value
}

resource "aws_vpc_security_group_ingress_rule" "site_from_worker" {
  security_group_id            = aws_security_group.site.id
  description                  = "The worker asks for runs"
  referenced_security_group_id = aws_security_group.worker.id
  ip_protocol                  = "tcp"
  from_port                    = 8080
  to_port                      = 8080
}

resource "aws_vpc_security_group_egress_rule" "site_out" {
  security_group_id = aws_security_group.site.id
  description       = "GitHub, Gemini, certificates and downloads"
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "-1"
}

resource "aws_vpc_security_group_egress_rule" "worker_https" {
  security_group_id = aws_security_group.worker.id
  description       = "GitHub and package downloads"
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
}

resource "aws_vpc_security_group_egress_rule" "worker_to_site" {
  security_group_id            = aws_security_group.worker.id
  description                  = "Asks for runs"
  referenced_security_group_id = aws_security_group.site.id
  ip_protocol                  = "tcp"
  from_port                    = 8080
  to_port                      = 8080
}

resource "aws_vpc_security_group_ingress_rule" "database_from_site" {
  security_group_id            = aws_security_group.database.id
  description                  = "The site"
  referenced_security_group_id = aws_security_group.site.id
  ip_protocol                  = "tcp"
  from_port                    = 5432
  to_port                      = 5432
}
