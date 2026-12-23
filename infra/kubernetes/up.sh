#!/bin/sh
# Starts README Runner in a local kind cluster. Safe to run again. Needs docker, kind, kubectl, Maven and a .env file.
set -eu
cd "$(dirname "$0")/../.."
k="kubectl --context kind-readme-runner -n readme-runner"

mvn -q -B -DskipTests package
docker build -q --target site -t readme-runner-site:local .
docker build -q --target worker -t readme-runner-worker:local .
docker build -q -t readme-runner-sandbox-host:local infra/sandbox-host

kind get clusters | grep -qx readme-runner || kind create cluster --name readme-runner --config infra/kubernetes/kind.yaml
kind load docker-image --name readme-runner readme-runner-site:local readme-runner-worker:local readme-runner-sandbox-host:local

$k apply -f infra/kubernetes/namespace.yaml
$k create secret generic app-keys --from-env-file=.env --dry-run=client -o yaml | $k apply -f -
# Made once. PostgreSQL only reads it when its disk is empty.
$k get secret database >/dev/null 2>&1 || $k create secret generic database --from-literal=password="$(openssl rand -hex 24)"

existed=$($k get deployments -o name)
$k apply -k infra/kubernetes
# The images keep the same name, so running pods don't notice new ones.
[ -z "$existed" ] || $k rollout restart deployment/site deployment/worker
for app in statefulset/postgres statefulset/kafka deployment/site deployment/worker; do
  $k rollout status "$app" --timeout=300s
done
echo "Ready. Open the site with: kubectl --context kind-readme-runner -n readme-runner port-forward service/site 8090:8080"
