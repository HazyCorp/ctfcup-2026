SHELL := /bin/sh
.DEFAULT_GOAL := help

PYTHON ?= python3

.PHONY: help secrets build up down status logs config

help:
	@printf '%s\n' 'make up / down / build / status / logs' 'make config: validate deployment'

secrets:
	$(PYTHON) scripts/generate-secrets.py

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
