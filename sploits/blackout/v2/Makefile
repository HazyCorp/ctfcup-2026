SHELL := /bin/sh
.DEFAULT_GOAL := help
.NOTPARALLEL:

PYTHON ?= python3
HOST ?= api
PORT ?= 8080
FLAG_ID ?=

.PHONY: help run test

help:
	@printf '%s\n' \
	  'make run  FLAG_ID="..."   Run the exploit against HOST:PORT' \
	  'make test                 Run every test exploit against HOST:PORT'

run:
	$(PYTHON) exploit.py "$(HOST):$(PORT)" '$(FLAG_ID)'

test:
	$(PYTHON) test_exploit_1.py "$(HOST):$(PORT)"
	$(PYTHON) test_exploit_2.py "$(HOST):$(PORT)"
	$(PYTHON) test_exploit_3.py "$(HOST):$(PORT)"
	$(PYTHON) test_exploit_4.py "$(HOST):$(PORT)"
