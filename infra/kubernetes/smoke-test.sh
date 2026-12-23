#!/bin/sh
# Runs a real repo in the cluster and checks that its history arrives through Kafka.
set -eu
k="kubectl --context kind-readme-runner -n readme-runner"
url=http://localhost:18090

$k port-forward service/site 18090:8080 >/dev/null &
trap 'kill $!' EXIT
curl -sf --retry 20 --retry-connrefused --retry-delay 1 "$url/actuator/health/readiness"; echo

id=$(curl -sf -H 'Content-Type: application/json' \
  -d '{"repoUrl":"https://github.com/render-examples/express-hello-world"}' "$url/runs" | sed 's/.*"id":"\([^"]*\).*/\1/')
echo "Run $id"
# The first run waits until the new worker has downloaded its images.
for _ in $(seq 150); do
  run=$(curl -sf "$url/runs/$id")
  case $run in *SUCCEEDED*|*FAILED*) break ;; esac
  sleep 4
done
echo "$run"
echo "$run" | grep -q SUCCEEDED

sleep 5
history=$($k exec postgres-0 -- psql -U readmerunner -tAc "SELECT string_agg(status, ' ' ORDER BY event_id) FROM run_history WHERE run_id = '$id'")
echo "History: $history"
[ "$history" = "QUEUED RUNNING SUCCEEDED" ]

# The site can reach the database and the worker can't. Checking both proves the test itself works.
reach="timeout 5 bash -c '</dev/tcp/postgres/5432'"
$k exec deployment/site -- sh -c "$reach"
if $k exec deployment/worker -c worker -- sh -c "$reach" 2>/dev/null; then
  echo "The worker can reach the database: network rules don't work here"
  # Docker Desktop's Linux kernel lacks what kind needs for them (NFT_QUEUE). In CI they must work.
  [ -z "${CI:-}" ] || exit 1
else
  echo "The worker can't reach the database"
fi
