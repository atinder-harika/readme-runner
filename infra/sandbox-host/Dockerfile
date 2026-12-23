FROM docker:29-dind

ARG GVISOR=20261223.0
RUN apk add --no-cache tar xfsprogs zstd \
 && cd /tmp \
 && url=https://storage.googleapis.com/gvisor/releases/release/$GVISOR/x86_64/gvisor.tar.zstd \
 && wget -q "$url" "$url.sha512" \
 && sha512sum -c gvisor.tar.zstd.sha512 \
 && mkdir gvisor && tar --zstd -xf gvisor.tar.zstd -C gvisor \
 && cp -r "$(dirname "$(find gvisor -name runsc -type f)")"/* /usr/local/bin/ \
 && rm -rf gvisor gvisor.tar.zstd* \
 && runsc install

COPY squid.conf allowed-sites.txt /etc/readme-runner/
COPY start.sh setup-network.sh /usr/local/bin/
RUN sed -i 's/\r$//' /usr/local/bin/*.sh /etc/readme-runner/* && chmod +x /usr/local/bin/*.sh

ENV DOCKER_HOST=unix:///var/run/docker.sock
ENTRYPOINT ["start.sh"]
HEALTHCHECK --interval=2s --start-period=60s CMD test -e /ready
