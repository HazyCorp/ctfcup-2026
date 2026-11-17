"""Five persistent flag stores and backward-compatible private state."""

import json
import secrets
from uuid import UUID
from gornilo import Verdict, PutRequest, GetRequest
from client import Client, require
from identity import object_id, prepare
from runtime import guarded

from documents import FLAGPLACES, store, read_payload


def load_state(request):
    try:
        state = json.loads(request.flag_id)

        if (
            not isinstance(state, dict)
            or state["version"] != 1
            or not 1 <= request.vuln_id <= len(FLAGPLACES)
            or state["place"] != request.vuln_id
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
