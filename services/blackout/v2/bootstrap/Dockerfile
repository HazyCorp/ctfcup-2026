FROM python:3-alpine@sha256:0f9552bb28711333da16915ec146f5e6bb44a7fdac9ced15dc17c2e0206346dd
# generate-secrets.py shells out to the openssl CLI for the OIDC signing key.
RUN apk add --no-cache openssl
WORKDIR /opt/blackout
COPY scripts/generate-secrets.py /opt/blackout/generate-secrets.py
ENTRYPOINT ["python3", "/opt/blackout/generate-secrets.py"]
