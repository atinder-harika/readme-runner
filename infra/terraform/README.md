# README Runner on AWS

Two servers and a database in us-east-2. **Nothing that costs money is created by default.**

| Always created, free | Only with `run_servers=true`, costs money |
|---|---|
| Network, firewall rules, permissions, empty places for the keys | Site server, worker server, their public IPs, PostgreSQL |

## Cost

Prices from the AWS price list for us-east-2 on 2026-12-23, for 730 hours a month, before tax:

| Part | Price | A month |
|---|---|---|
| Worker, m7i-flex.large (8 GB) | $0.09576 an hour | $69.90 |
| Site, t3.small (2 GB) | $0.0208 an hour | $15.18 |
| Database, db.t4g.micro | $0.016 an hour | $11.68 |
| Two public IPv4 addresses | $0.005 an hour each | $7.30 |
| Server disks, 80 GB gp3 | $0.08 per GB | $6.40 |
| Database disk, 20 GB gp3 | $0.115 per GB | $2.30 |
| **Total** | about $0.15 an hour | **$112.76** |

Downloads by visitors come on top, but they are small. With `worker_type=t3.small` the total is $58.04, but 2 GB only fits small repos with one part.

## Use it

Sign in with `aws login`. Terraform needs the login as variables, in PowerShell:

```powershell
aws configure export-credentials --format powershell | Invoke-Expression
```

1. `terraform init`, then `terraform plan`. It should say that nothing changes.
2. Set the real keys. Terraform never reads or stores them:
   `aws ssm put-parameter --overwrite --type SecureString --name /readme-runner/worker-token --value (Read-Host)`.
   Do the same for `github-token` and `gemini-api-key`.
3. Start it: `terraform apply -var run_servers=true`
4. Look at the site while it's closed to the public (needs the Session Manager plugin):
   `aws ssm start-session --target <site_id> --document-name AWS-StartPortForwardingSession --parameters portNumber=8080,localPortNumber=8081`,
   then http://localhost:8081
5. To open it, point the domain at `site_ip` and add `-var open_to_public=true`. Only do this once visitors have to log in.
6. **Stop paying:** `terraform apply`. Without the variable, the servers and the database are deleted, with all runs in it.

The servers download their images from ghcr.io, where CI puts them on every push to `main`. The images must be public there.

The state is a file on one computer. Losing `terraform.tfstate` means Terraform forgets what it created.
