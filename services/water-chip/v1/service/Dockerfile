# syntax=docker/dockerfile:1

FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
RUN groupadd -r app && useradd -r -g app -u 10001 app \
    && mkdir -p /var/waterchip && chown -R app:app /var/waterchip
WORKDIR /app
COPY --from=build /build/target/waterchip.jar /app/waterchip.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/waterchip.jar"]
