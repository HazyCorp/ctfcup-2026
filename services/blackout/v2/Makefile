SHELL := /bin/sh
.DEFAULT_GOAL := help

.PHONY: help build up down status logs config rotate-oidc

help:
	@printf '%s\n' 'make up / down / build / status / logs' 'make config: validate deployment' 'make rotate-oidc: rotate the OIDC signing key'

build:
	docker compose build

up:
	docker compose up -d --build --wait

down:
	docker compose down

status:
	docker compose ps

logs:
	docker compose logs --tail=100

config:
	docker compose config --quiet

rotate-oidc:
	docker compose run --rm --no-deps bootstrap-secrets --directory /run/secrets --rotate-oidc
	docker compose up -d --force-recreate --no-deps api
