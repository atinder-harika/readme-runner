#!/bin/sh
# Local stand-in for the EC2 worker host: its own Docker, with gVisor and disk quotas.
set -eu

# Docker can only limit a volume's size on XFS with project quotas, so its data lives on an XFS disk image.
image=/data/docker.xfs
if [ ! -f "$image" ]; then
  truncate -s 40G "$image"
  # These features are too new for Docker Desktop's Linux kernel (5.15), which refuses to mount them.
  mkfs.xfs -q -m metadir=0,autofsck=0 -i nrext64=0,exchange=0 -n parent=0 "$image"
fi
for n in $(seq 0 31); do [ -e "/dev/loop$n" ] || mknod "/dev/loop$n" b 7 "$n"; done
mkdir -p /var/lib/docker
mount -o loop,pquota "$image" /var/lib/docker

rm -f /var/run/docker.pid /var/run/docker/containerd/containerd.pid
# "dind" is Docker's own wrapper. It makes CPU, memory and process limits work inside a container.
# Without the limit, Kubernetes allows a billion open files, and squid reserves memory for each of them.
dind dockerd --host unix:///var/run/docker.sock --default-ulimit nofile=65536:65536 &
until docker info >/dev/null 2>&1; do sleep 1; done
setup-network.sh
touch /ready
wait
