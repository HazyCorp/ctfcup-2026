SHELL := /bin/sh
.DEFAULT_GOAL := help
.NOTPARALLEL:

PYTHON ?= python3
VENV ?= .venv
HOST ?= 127.0.0.1
CHECKER_PORT ?= 8080
OUTPUT ?= ../../../services/blackout/v1/.artifacts/checker
RETENTION_SECONDS ?= 960
ROUND_SECONDS ?= 60
WORKERS ?= 5
IMAGE ?= blackout-checker:v1
COMPOSE_PROJECT_NAME ?= grid-dispatch
DOCKER_NETWORK ?= $(COMPOSE_PROJECT_NAME)_portal
DOCKER_HOSTNAME ?= api
VENV_PYTHON := $(VENV)/bin/python
export CHECKER_PORT

.PHONY: help setup info check test test-unit test-integration test-retention \
 docker-build docker-info docker-check docker-test

help:
	@printf '%s\n' \
	  'make setup             Create venv and install pinned dependencies' \
	  'make info              Print Gornilo flagplace metadata' \
	  'make check             Check the running service (HOST=127.0.0.1)' \
	  'make test              Protocol tests and real HTTP integration test' \
	  'make test-unit         Offline HTTP fault-injection tests' \
	  'make test-integration  Real check/put/get for all five flagplaces' \
	  'make test-retention    Real 16-minute retention test; one round per minute' \
	  'make docker-build      Build the checker image' \
	  'make docker-info       Print metadata from the checker image' \
	  'make docker-check      Check api:8080 in the $(COMPOSE_PROJECT_NAME)_portal Docker network' \
	  'make docker-test       Gornilo test in Docker; private output saved under OUTPUT' \
	  'Overrides: HOST, CHECKER_PORT, VENV, OUTPUT, RETENTION_SECONDS, ROUND_SECONDS,' \
	  '           WORKERS, IMAGE, DOCKER_NETWORK, DOCKER_HOSTNAME' \
	  'Service startup is separate: make -C ../../../services/blackout/v1 up. Tests create persistent data.'

$(VENV_PYTHON):
	$(PYTHON) -m venv "$(VENV)"

$(VENV)/.requirements-installed: requirements.txt $(VENV_PYTHON)
	"$(VENV_PYTHON)" -m pip install -r requirements.txt
	@touch "$@"

setup: $(VENV)/.requirements-installed

# Gornilo returns 101 on success. Normalize it for make, preserving failures.
define gornilo_action
	@$(1); status=$$?; case $$status in 101) exit 0;; 0) exit 1;; *) exit $$status;; esac
endef

info: setup
	$(call gornilo_action,"$(VENV_PYTHON)" checker.py info)

check: setup
	$(call gornilo_action,"$(VENV_PYTHON)" checker.py check "$(HOST)")

test: test-unit test-integration test-coverage

.PHONY: test-coverage
test-coverage: setup
	"$(VENV_PYTHON)" ../audit_coverage.py v1 "$(HOST)"

test-unit: setup
	"$(VENV_PYTHON)" -m unittest discover -s . -p 'test_*.py' -v

test-integration: setup
	"$(VENV_PYTHON)" test_integration.py "$(HOST)" --workers "$(WORKERS)" \
	  --report "$(OUTPUT)/integration.json"

test-retention: setup
	"$(VENV_PYTHON)" test_integration.py "$(HOST)" --workers "$(WORKERS)" \
	  --retention "$(RETENTION_SECONDS)" --round-seconds "$(ROUND_SECONDS)" \
	  --report "$(OUTPUT)/retention.json"

docker-build:
	docker build -t "$(IMAGE)" .

docker-info:
	$(call gornilo_action,docker run --rm "$(IMAGE)" info)

docker-check:
	$(call gornilo_action,docker run --rm --network "$(DOCKER_NETWORK)" -e CHECKER_PORT "$(IMAGE)" check "$(DOCKER_HOSTNAME)")

docker-test:
	@mkdir -p "$(OUTPUT)"
	@umask 077; docker run --rm --network "$(DOCKER_NETWORK)" -e CHECKER_PORT \
	  "$(IMAGE)" test "$(DOCKER_HOSTNAME)" > "$(OUTPUT)/docker-test.log" 2>&1; \
	  status=$$?; printf 'Gornilo test exit code: %s; private log: %s\n' "$$status" "$(OUTPUT)/docker-test.log"; exit $$status
