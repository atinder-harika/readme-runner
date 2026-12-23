#!/bin/bash
# Runs once, when the site's server starts for the first time.
set -euo pipefail
dnf install -y docker
systemctl enable --now docker

key() {
  local value
  value=$(aws ssm get-parameter --region us-east-2 --with-decryption --name "/readme-runner/$1" --query Parameter.Value --output text)
  [ "$value" = not-set ] || echo "$value"
}
worker_token=$(key worker-token)
[ -n "$worker_token" ] || { echo "Set /readme-runner/worker-token first"; exit 1; }
login_id=$(key github-client-id)
login_secret=$(key github-client-secret)
# Without these the site has no login, and anyone could start runs.
[ -n "$login_id" ] && [ -n "$login_secret" ] || { echo "Set /readme-runner/github-client-id and -secret first"; exit 1; }

umask 077
cat > /etc/readme-runner.env <<END
WORKER_TOKEN=$worker_token
GITHUB_TOKEN=$(key github-token)
GEMINI_API_KEY=$(key gemini-api-key)
GITHUB_CLIENT_ID=$login_id
GITHUB_CLIENT_SECRET=$login_secret
SPRING_DATASOURCE_URL=jdbc:postgresql://${database}:5432/readmerunner?sslmode=require
SPRING_DATASOURCE_PASSWORD=$(key database-password)
SITE_URL=https://${domain}
SERVER_FORWARD_HEADERS_STRATEGY=native
END

# They share the server's network, and the firewall keeps Kafka's port closed.
start() { docker run -d --restart unless-stopped --network host "$@"; }
start --name kafka -e KAFKA_HEAP_OPTS="-Xms256m -Xmx400m" apache/kafka:4.2.0
start --name site --env-file /etc/readme-runner.env --memory 768m ghcr.io/atinder-harika/readme-runner-site:main
# Caddy gets and renews the HTTPS certificate by itself.
cat > /etc/Caddyfile <<END
${domain} {
  respond /internal/* 404
  respond /actuator/* 404
  reverse_proxy localhost:8080
}
END
start --name caddy -v /etc/Caddyfile:/etc/caddy/Caddyfile:ro -v caddy:/data caddy:2
