# README Runner on AWS

Two servers and a database in us-east-2. **Nothing that costs money is created by default.**

| Always created, free | Only with `run_servers=true`, costs money |
|---|---|
| Network, firewall rules, permissions, places for the keys | Site server, worker server, their public IPs, PostgreSQL |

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

The price is per hour because AWS rents out whole servers: they cost the same busy or idle. So the site is only up when someone needs to see it. A three hour demo costs about $0.46.

## Before the first time

1. Install the AWS CLI and Terraform, then sign in with `aws login`.
2. Push to `main`. CI then puts the images on ghcr.io, and they must be public there.
3. Make a GitHub OAuth app at https://github.com/settings/developers with the callback URL `https://githubcheck.atinder.dev/login/oauth2/code/github`.
4. Set the real keys: `worker-token`, `github-client-id`, `github-client-secret`, `github-token` and `gemini-api-key`. Terraform never reads or stores them:

```powershell
aws ssm put-parameter --region us-east-2 --overwrite --type SecureString --name /readme-runner/github-client-id --value (Read-Host)
```

## Put it live, and take it down

```powershell
infra\terraform\live.ps1 up
```

1. Read what Terraform wants to create and type `yes`. The database takes about 8 minutes.
2. In Cloudflare, set the `A` record `githubcheck` to the address it prints, which is new every time. Choose "DNS only", because the server gets its own HTTPS certificate.
3. Wait for HTTPS, usually 5 to 10 minutes, then open https://githubcheck.atinder.dev and start a run to test the worker.

When you're done, take it down:

```powershell
infra\terraform\live.ps1 down
```

This deletes the servers and the database, with all runs in it. The free parts and the keys stay, so the next `up` needs no setup. Delete the `A` record too, because AWS can give the address to someone else.

To see the site without opening it to the public, use `terraform apply -var run_servers=true` and AWS Session Manager.

The state is a file on one computer. Losing `terraform.tfstate` means Terraform forgets what it created.
