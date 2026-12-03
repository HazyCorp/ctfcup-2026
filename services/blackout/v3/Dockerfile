# syntax=docker/dockerfile:1.18.0@sha256:dabfc0969b935b2080555ace70ee69a5261af8a8f1b4df97b9e7fbcf6722eddf
FROM node:22.14.0-bookworm-slim@sha256:1c18d9ab3af4585870b92e4dbc5cac5a0dc77dd13df1a5905cea89fc720eb05b AS frontend
WORKDIR /build/frontend
COPY frontend/package*.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM clojure:temurin-21-tools-deps-1.12.0.1530@sha256:6c5d64a6d35d348ad0c155d49173c985bf5d79f5875ed539b92550d410f66938 AS build
WORKDIR /build
COPY deps.edn build.clj ./
RUN --mount=type=cache,target=/root/.m2 clojure -P && clojure -P -T:build
ADD --checksum=sha256:5f9d1f10056ed2b246fbb19543519b8066cda23d6aff19022dbdb84402d6c3ab https://repo.maven.apache.org/maven2/io/opentelemetry/javaagent/opentelemetry-javaagent/2.33.0/opentelemetry-javaagent-2.33.0.jar /build/opentelemetry-javaagent.jar
# ACCP supplies native RSA/AES/SHA while preserving the JCA/Spring APIs.
ARG TARGETARCH
ADD --checksum=sha256:e03899f5cc33de706b5059a62107b5a3262dd2816d4295d998f0fb843db0c80d https://repo.maven.apache.org/maven2/software/amazon/cryptools/AmazonCorrettoCryptoProvider/2.5.0/AmazonCorrettoCryptoProvider-2.5.0-linux-aarch_64.jar /build/crypto-arm64.jar
ADD --checksum=sha256:94e92977ee52af1f50cf6744684c214f300e668ee6e1793be1802b209543dc9f https://repo.maven.apache.org/maven2/software/amazon/cryptools/AmazonCorrettoCryptoProvider/2.5.0/AmazonCorrettoCryptoProvider-2.5.0-linux-x86_64.jar /build/crypto-amd64.jar
RUN cp "/build/crypto-${TARGETARCH}.jar" /build/crypto.jar
COPY src/ src/
COPY java/ java/
COPY resources/ resources/
COPY --from=frontend /build/frontend/dist/ resources/public/
RUN --mount=type=cache,target=/root/.m2 clojure -T:build uber

FROM eclipse-temurin:21.0.8_9-jre-jammy@sha256:db1689535962d757a5adabf57387584ed543d38c0b9d1fe870123ea362ad73b0 AS runtime
RUN apt-get update && apt-get install -y --no-install-recommends make=4.3-4.1build1 curl \
    && rm -rf /var/lib/apt/lists/* \
    && install -d -m 0750 -o 10001 -g 10001 /var/log/portal
WORKDIR /app
COPY --from=build /build/target/portal.jar /app/portal.jar
COPY --chmod=0444 --from=build /build/crypto.jar /app/crypto.jar
COPY --chmod=0444 --from=build /build/opentelemetry-javaagent.jar /app/opentelemetry-javaagent.jar
COPY Makefile /app/Makefile
COPY --chmod=0555 scripts/run-app.sh scripts/healthcheck.sh /app/scripts/
USER 10001:10001
ENV PORTAL_JAR=/app/portal.jar PORTAL_CRYPTO_JAR=/app/crypto.jar PORTAL_NATIVE_CRYPTO=true
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8"
EXPOSE 8080
ENTRYPOINT ["make", "--no-print-directory"]
CMD ["run-api"]
