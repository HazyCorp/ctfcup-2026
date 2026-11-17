#!/usr/bin/env python3
"""Five independent flag stores; all access goes through the public HTTP API."""

import csv
import json
import secrets
import signal
from uuid import UUID

from gornilo import CheckRequest, GetRequest, NewChecker, PutRequest, Verdict, VulnChecker

from client import Client, require
from identity import prepare, object_id
from documents import store, read_payload

checker = NewChecker()
ACTION_TIMEOUT = 50  # Leave ten seconds of the one-minute round for scheduling.
FLAGPLACES = (
    ("asset", "restrictions"),
    ("incident", "description"),
    ("switching", "steps[0].condition"),
    ("shift", "summary"),
    ("file", "content"),
)


def guarded(operation):
    def timeout(signum, frame):
        raise Verdict.DOWN("Checker action exceeded 50 seconds")

    previous = signal.signal(signal.SIGALRM, timeout)
    signal.setitimer(signal.ITIMER_REAL, ACTION_TIMEOUT)
    try:
        return operation()
    except (KeyError, IndexError, TypeError, ValueError, UnicodeError, csv.Error):
        # Only protocol parsing is done here; private state is validated separately.
        raise Verdict.MUMBLE("Unexpected response structure")
    finally:
        signal.setitimer(signal.ITIMER_REAL, 0)
        signal.signal(signal.SIGALRM, previous)


def load_state(request):
    try:
        state = json.loads(request.flag_id)
        if (
            not isinstance(state, dict)
            or state["version"] != 1
            or state["place"] != request.vuln_id
            or not 1 <= request.vuln_id <= len(FLAGPLACES)
        ):
            raise ValueError()
        for field in ("organization_id", "object_id"):
            UUID(state[field])
        for field in ("email", "password", "prefix", "suffix"):
            if not isinstance(state[field], str) or not state[field]:
                raise ValueError()
        return state
    except (ValueError, TypeError, KeyError, AttributeError):
        raise Verdict.CHECKER_ERROR("Invalid private flag state")


def put_flag(request: PutRequest) -> Verdict:
    def operation():
        with Client(request.hostname) as client:
            state = prepare(client)
            prefix = "Запись осмотра " + secrets.token_hex(12) + "\nКонтрольная отметка: "
            suffix = "\nПодтверждено диспетчером. " + secrets.token_hex(12)
            payload = prefix + request.flag + suffix
            row = store(client, state["district_id"], request.vuln_id, payload)
            identifier = object_id(row)
            require(
                read_payload(client, request.vuln_id, identifier) == payload,
                "Stored document differs from submitted document",
            )
            state.update(
                version=1, place=request.vuln_id, object_id=identifier, prefix=prefix, suffix=suffix
            )
            # Public routing identifiers only. Neither flag nor password is public.
            public = {
                "organization_id": client.organization,
                "type": FLAGPLACES[request.vuln_id - 1][0],
                "id": identifier,
                "email": state["email"],
            }
            return Verdict.OK_WITH_FLAG_ID(
                json.dumps(public, separators=(",", ":")), json.dumps(state, separators=(",", ":"))
            )

    return guarded(operation)


def get_flag(request: GetRequest) -> Verdict:
    state = load_state(request)

    def operation():
        with Client(request.hostname) as client:
            client.post(
                "/api/auth/login",
                {"email": state["email"], "password": state["password"]},
                missing=True,
            )
            client.organization = state["organization_id"]
            actual = read_payload(client, request.vuln_id, state["object_id"], missing=True)
            if actual != state["prefix"] + request.flag + state["suffix"]:
                raise Verdict.CORRUPT("Stored flag or surrounding document was modified")
            return Verdict.OK()

    return guarded(operation)


@checker.define_check
def check_service(request: CheckRequest) -> Verdict:
    def operation():
        from scenarios import run_all

        run_all(request.hostname)
        return Verdict.OK()

    return guarded(operation)


class FlagChecker(VulnChecker):
    put = staticmethod(put_flag)
    get = staticmethod(get_flag)


for kind, field in FLAGPLACES:
    checker.define_vuln(f"{kind}.{field}: JSON organization_id/type/id/email")(FlagChecker)


if __name__ == "__main__":
    checker.run()
