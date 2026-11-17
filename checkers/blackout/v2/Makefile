SHELL := /bin/sh
.DEFAULT_GOAL := help
.NOTPARALLEL:

PYTHON ?= python3
VENV ?= .venv
HOST ?= 127.0.0.1
CHECKER_PORT ?= 8080
IMAGE ?= blackout-checker:v2
COMPOSE_PROJECT_NAME ?= blackout-v2
DOCKER_NETWORK ?= $(COMPOSE_PROJECT_NAME)_portal
DOCKER_HOSTNAME ?= api
VENV_PYTHON := $(VENV)/bin/python
export CHECKER_PORT

.PHONY: help setup info check test test-unit test-integration test-coverage docker-build docker-info docker-check

help:
	@printf '%s\n' \
	  'make setup       Install pinned dependencies' \
	  'make info        Print Gornilo flagplace metadata' \
	  'make check       Run CHECK (HOST=127.0.0.1, CHECKER_PORT=8080)' \
	  'make test        Protocol, CLI flag roundtrips and API coverage' \
	  'make docker-build / docker-info / docker-check'

$(VENV_PYTHON):
	$(PYTHON) -m venv "$(VENV)"

$(VENV)/.requirements-installed: requirements.txt $(VENV_PYTHON)
	"$(VENV_PYTHON)" -m pip install -r requirements.txt
	@touch "$@"

setup: $(VENV)/.requirements-installed

# Gornilo returns 101 on success. Preserve unexpected exit codes.
define gornilo_action
	@$(1); status=$$?; case $$status in 101) exit 0;; 0) exit 1;; *) exit $$status;; esac
endef

info: setup
	$(call gornilo_action,"$(VENV_PYTHON)" checker.py info)

check: setup
	$(call gornilo_action,"$(VENV_PYTHON)" checker.py check "$(HOST)")

test: test-unit test-integration test-coverage

test-unit: setup
	"$(VENV_PYTHON)" -m unittest discover -s . -p 'test_*.py' -v

test-integration: setup
	"$(VENV_PYTHON)" test_integration.py "$(HOST)"

test-coverage: setup
	"$(VENV_PYTHON)" ../audit_coverage.py v2 "$(HOST)"

docker-build:
	docker build -t "$(IMAGE)" .

docker-info:
	$(call gornilo_action,docker run --rm "$(IMAGE)" info)

docker-check:
	$(call gornilo_action,docker run --rm --network "$(DOCKER_NETWORK)" -e CHECKER_PORT "$(IMAGE)" check "$(DOCKER_HOSTNAME)")
