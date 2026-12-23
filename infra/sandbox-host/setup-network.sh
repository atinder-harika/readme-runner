#!/bin/sh
# Creates the install network and its proxy. Safe to run again.
set -eu

# internal: no route out. isolated: the sandbox can't reach services on the host either.
docker network inspect rr-install >/dev/null 2>&1 || docker network create \
  --internal \
  --opt com.docker.network.bridge.gateway_mode_ipv4=isolated \
  --subnet 172.30.0.0/24 \
  rr-install

docker rm -f rr-proxy >/dev/null 2>&1 || true
docker create --name rr-proxy --restart unless-stopped \
  --volume /etc/readme-runner:/etc/readme-runner:ro \
  --entrypoint squid \
  ubuntu/squid@sha256:6a097f68bae708cedbabd6188d68c7e2e7a38cedd05a176e1cc0ba29e3bbe029 -N -f /etc/readme-runner/squid.conf
# A fixed address, because Docker's built-in DNS doesn't work inside gVisor.
docker network connect --ip 172.30.0.2 rr-install rr-proxy
docker start rr-proxy
