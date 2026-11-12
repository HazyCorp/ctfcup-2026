FROM python:3.12-slim

RUN useradd -m -u 10001 app
WORKDIR /app
COPY app.py /app/app.py
RUN mkdir -p /var/example/data && chown -R app:app /var/example
USER app
EXPOSE 8080
# unbuffered so logs reach `docker logs`; no third-party deps (stdlib only)
CMD ["python3", "-u", "/app/app.py"]
