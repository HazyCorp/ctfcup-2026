FROM debian:bookworm-slim AS build
RUN apt-get update \
 && apt-get install -y --no-install-recommends gcc make libc6-dev \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY . .
RUN make


FROM debian:bookworm-slim
RUN useradd -m -u 1000 ctf
COPY --from=build /src/wind-landing /usr/local/bin/wind-landing
COPY --from=build /src/static /srv/wind-landing/static
USER ctf
ENV WS_STATIC=/srv/wind-landing/static PORT=8080
EXPOSE 8080
CMD ["/usr/local/bin/wind-landing"]
