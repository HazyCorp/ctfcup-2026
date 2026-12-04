#!/usr/bin/env python3
"""WATERCHIP v4 checker (Gornilo).

The flag is a water chip recovery key. put registers a fresh operator,
brings a chip to the ACTIVE state and stores the flag in its recoveryKey;
get logs back in and reads the owner's maintenance view. The check covers
the v1 contract plus v2 telemetry history/search, chip status and
regional reports, the v3 calibration profiles with a precompiled
benign purification rule, and the v4 automatic diagnostic exports.

CLI (Gornilo):
    checker.py check <hostname>
    checker.py put   <hostname> <flag_id> <flag> <vuln_id>
    checker.py get   <hostname> <flag_id> <flag> <vuln_id>
    checker.py info
"""
import json

import requests
from gornilo import (CheckRequest, GetRequest, NewChecker, PutRequest,
                     Verdict, VulnChecker)

import flags

checker = NewChecker()

PORT = 8080


def _base_url(hostname: str) -> str:
    """The checksystem passes only the host/IP, so default to the published
    port 8080. An explicit ``host:port`` (local testing) is kept as is."""
    host = hostname.strip()
    if ":" not in host:
        host = f"{host}:{PORT}"
    return f"http://{host}"


def _verdict_for(exc: Exception) -> Verdict:
    if isinstance(exc, (requests.ConnectionError, requests.Timeout)):
        return Verdict.DOWN("service is unreachable")
    if isinstance(exc, requests.RequestException):
        return Verdict.MUMBLE("HTTP transport failure")
    if isinstance(exc, flags.ContractError):
        return Verdict.MUMBLE(str(exc) or "contract violation")
    if isinstance(exc, AssertionError):
        return Verdict.MUMBLE(str(exc) or "functional check failed")
    import traceback
    traceback.print_exc()
    return Verdict.MUMBLE("unexpected checker error")


def _state_from(flag_id: str) -> dict:
    """Private state out of whatever the checksystem passes: the raw private
    blob or the full {public_flag_id, private_content} envelope."""
    try:
        obj = json.loads(flag_id)
    except (TypeError, ValueError):
        return {}
    if not isinstance(obj, dict):
        return {}
    private = obj.get("private_content")
    if isinstance(private, str):
        try:
            obj = json.loads(private)
        except ValueError:
            return {}
    if isinstance(obj, dict) and isinstance(obj.get("chip_id"), int):
        return obj
    return {}


@checker.define_check
def check_service(request: CheckRequest) -> Verdict:
    base_url = _base_url(request.hostname)
    try:
        flags.check_full(base_url)
    except Exception as exc:
        return _verdict_for(exc)
    return Verdict.OK()


@checker.define_vuln("flag is a water chip recovery key")
class RecoveryKeyChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        try:
            public_locator, private_state = flags.put_flag(base_url, request.flag)
        except Exception as exc:
            return _verdict_for(exc)
        return Verdict.OK_WITH_FLAG_ID(json.dumps(public_locator), json.dumps(private_state))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        state = _state_from(request.flag_id)
        if not state:
            return Verdict.CHECKER_ERROR("flag_id is not a water-chip private state")
        try:
            found = flags.get_flag(base_url, state, request.flag)
        except Exception as exc:
            return _verdict_for(exc)
        return Verdict.OK() if found else Verdict.CORRUPT("flag is gone from the chip")


if __name__ == "__main__":
    checker.run()
