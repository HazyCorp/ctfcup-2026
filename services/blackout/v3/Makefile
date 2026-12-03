SHELL := /bin/sh
.DEFAULT_GOAL := help

PORTAL_JAR ?= target/portal.jar
export PORTAL_JAR

RUN_TARGETS := run-api run-worker run-ingest run-outbox run-simulator
BOOTSTRAP_TARGETS := bootstrap-secrets bootstrap-database bootstrap-infrastructure bootstrap-temporal bootstrap-seed

.PHONY: help up down build status logs healthcheck migrate run-migrations $(RUN_TARGETS) $(BOOTSTRAP_TARGETS)

help:
	@printf '%s\n' 'make up / down / build / status / logs'

$(RUN_TARGETS):
	@exec ./scripts/run-app.sh $(@:run-%=%)

$(BOOTSTRAP_TARGETS):
	@exec ./scripts/run-app.sh bootstrap $(@:bootstrap-%=%)

healthcheck:
	@exec ./scripts/healthcheck.sh

run-migrations:
	@exec ./scripts/run-app.sh bootstrap migrate

migrate:
	docker compose run --rm --no-deps bootstrap-database run-migrations

up:
	docker compose up -d

down:
	docker compose down

build:
	docker compose build

status:
	docker compose ps -a

logs:
	docker compose logs --tail=100 api worker ingest outbox simulator
