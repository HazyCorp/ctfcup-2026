# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jre
RUN groupadd -r app && useradd -r -g app -u 10001 app
WORKDIR /app
COPY app/telemetryd.jar /app/telemetryd.jar
COPY app/lib/ /app/lib/
USER app
EXPOSE 9090
ENTRYPOINT ["java", "-jar", "/app/telemetryd.jar"]
