# Runtime image for one service of radio v4. Self-contained: builds from
# the prebuilt, stripped executables in ./bin and hardens the runtime (no
# shells/interpreters, no egress).
FROM ubuntu:22.04
ARG SERVICE_NAME
RUN apt-get update && apt-get install -y --no-install-recommends \
      libboost-system1.74.0 \
      libssl3 \
      libpqxx-6.4 \
      libpq5 \
      libhiredis0.14 \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -r app && useradd -r -g app -s /usr/sbin/nologin app \
    && mkdir -p /app /data/radio && chown -R app:app /app /data/radio
COPY bin/${SERVICE_NAME} /app/service
COPY supervisor /app/supervisor
RUN chmod 0755 /app/service /app/supervisor \
    && rm -rf /bin /sbin /usr/bin /usr/sbin /usr/local/bin /usr/local/sbin \
              /usr/share/doc /usr/share/man /usr/share/info /usr/share/locale \
              /var/lib/dpkg /var/lib/apt /var/cache/apt /etc/alternatives
USER app
WORKDIR /app
ENTRYPOINT ["/app/supervisor"]
