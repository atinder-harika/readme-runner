#!/bin/bash
# Runs once, when the worker's server starts for the first time.
set -euo pipefail
dnf install -y docker
systemctl enable --now docker

token=$(aws ssm get-parameter --region us-east-2 --with-decryption --name /readme-runner/worker-token --query Parameter.Value --output text)
[ "$token" != not-set ] || { echo "Set /readme-runner/worker-token first"; exit 1; }
(umask 077; printf 'WORKER_TOKEN=%s\nAPI_URL=http://${site}:8080\nDOCKER_HOST=unix:///sandbox/docker.sock\n' "$token" > /etc/readme-runner.env)

# The same two containers as in Kubernetes: Docker with gVisor, and the worker that controls it.
docker run -d --name sandbox-host --restart unless-stopped --privileged -v sandbox:/run -v data:/data \
  ghcr.io/atinder-harika/readme-runner-sandbox-host:main
until docker exec sandbox-host test -e /ready; do sleep 2; done
docker run -d --name worker --restart unless-stopped --env-file /etc/readme-runner.env -v sandbox:/sandbox \
  --user 1000:2375 --cap-drop ALL --security-opt no-new-privileges ghcr.io/atinder-harika/readme-runner-worker:main
