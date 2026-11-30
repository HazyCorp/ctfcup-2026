FROM debian:bookworm-slim AS build
RUN apt-get update \
 && apt-get install -y --no-install-recommends g++ make libc6-dev \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY . .
RUN make


FROM debian:bookworm-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends wget \
 && rm -rf /var/lib/apt/lists/*
RUN useradd -m -u 1000 wind-station
COPY --from=build /src/kviatord /usr/local/bin/kviatord
USER wind-station
ENV PORT=8080 WS_KV_MAX=20000
EXPOSE 8080
CMD ["/usr/local/bin/kviatord"]
