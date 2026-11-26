SHELL := /bin/sh
.DEFAULT_GOAL := help

PYTHON ?= python3

.PHONY: help secrets build up down status logs config

help:
	@printf '%s\n' 'make up / down / build / status / logs' 'make config: validate deployment'

secrets:
	@if [ -s .secrets/oidc-bundle ] && [ ! -e .secrets/oidc-activation/state.json ] && \
	    [ -n "$$(docker compose ps -q --status running api)" ]; then \
	    docker compose exec -T api cat /run/blackout/jwks.json | \
	        $(PYTHON) scripts/generate-secrets.py --legacy-active-jwks -; \
	else $(PYTHON) scripts/generate-secrets.py; fi

build:
	docker compose build

up: secrets
	docker compose up -d --build --wait

down:
	docker compose down

status:
	docker compose ps

logs:
	docker compose logs --tail=100

config: secrets
	docker compose config --quiet
