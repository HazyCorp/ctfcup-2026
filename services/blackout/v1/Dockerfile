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
COPY src/ src/
COPY resources/ resources/
COPY --from=frontend /build/frontend/dist/ resources/public/
RUN --mount=type=cache,target=/root/.m2 clojure -T:build uber

FROM eclipse-temurin:21.0.8_9-jre-jammy@sha256:db1689535962d757a5adabf57387584ed543d38c0b9d1fe870123ea362ad73b0 AS runtime
RUN apt-get update && apt-get install -y --no-install-recommends make=4.3-4.1build1 \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /build/target/portal.jar /app/portal.jar
COPY --chmod=0444 --from=build /build/opentelemetry-javaagent.jar /app/opentelemetry-javaagent.jar
COPY Makefile /app/Makefile
COPY --chmod=0555 scripts/run-app.sh scripts/healthcheck.sh /app/scripts/
USER 10001:10001
ENV PORTAL_JAR=/app/portal.jar
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8"
EXPOSE 8080
ENTRYPOINT ["make", "--no-print-directory"]
CMD ["run-api"]
