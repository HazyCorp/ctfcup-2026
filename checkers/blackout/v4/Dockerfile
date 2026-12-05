FROM python:3.14.7-slim-bookworm
RUN apt-get update && apt-get install -y --no-install-recommends git ca-certificates \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /checker
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY checker.py check_cli.py client.py transport.py http_response.py cookie_state.py outcomes.py documents.py \
     flags.py identity.py runtime.py fuzz.py ./
COPY scenarios/ ./scenarios/
RUN python -c 'import check_cli; import gornilo'

USER 65534:65534
ENTRYPOINT ["python", "/checker/checker.py"]
