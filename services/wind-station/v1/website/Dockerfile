FROM debian:bookworm-slim AS build
RUN apt-get update \
 && apt-get install -y --no-install-recommends gcc make libc6-dev \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY . .
RUN make


FROM debian:bookworm-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/*
RUN useradd -m -u 1000 wind-station
COPY --from=build /src/wind-landing /usr/local/bin/wind-landing
COPY --from=build /src/static /srv/wind-landing/static
RUN mkdir -p /srv/wind-landing/uploads && chown -R wind-station:wind-station /srv/wind-landing
WORKDIR /srv/wind-landing
USER wind-station
ENV WS_STATIC=/srv/wind-landing/static WS_UPLOADS=/srv/wind-landing/uploads PORT=8080
EXPOSE 8080
CMD ["/usr/local/bin/wind-landing"]
