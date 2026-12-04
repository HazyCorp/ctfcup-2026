# syntax=docker/dockerfile:1

FROM debian:12-slim
RUN groupadd -r app && useradd -r -g app -u 10001 app \
    && mkdir -p /var/waterchip && chown -R app:app /var/waterchip
WORKDIR /app
COPY app/waterchip /app/waterchip
USER app
EXPOSE 8080
ENTRYPOINT ["/app/waterchip"]
