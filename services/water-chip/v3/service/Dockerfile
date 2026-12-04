# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jre
RUN groupadd -r app && useradd -r -g app -u 10001 app \
    && mkdir -p /var/waterchip && chown -R app:app /var/waterchip
WORKDIR /app
COPY app/waterchip.jar /app/waterchip.jar
COPY app/lib/ /app/lib/
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/waterchip.jar"]
