FROM python:3.12.12-slim-bookworm
RUN apt-get update && apt-get install -y --no-install-recommends git ca-certificates \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /checker
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY checker.py client.py identity.py documents.py transport.py http_response.py cookie_state.py fuzz.py ./
COPY scenarios/ ./scenarios/
USER 65534:65534
ENTRYPOINT ["python", "/checker/checker.py"]
