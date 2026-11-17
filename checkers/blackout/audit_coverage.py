#!/usr/bin/env python3
"""Run the real CHECK and enforce its reviewed HTTP/action/PUT-read inventory.

Usage: v2/.venv/bin/python audit_coverage.py v2 http://localhost:8080
Reports contain route templates and counts only, never credentials or payloads.
This measures public contract coverage, not SQL/Clojure branch coverage.
"""

import argparse
import json
from pathlib import Path
import re
import sys
import threading
import time
from types import SimpleNamespace
from unittest.mock import patch

ROOT = Path(__file__).resolve().parent
UUID = re.compile(r"/[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}(?=/|$)")


def route(path):
    return UUID.sub("/:id", path.split("?", 1)[0])


def inventory(version):
    endpoints = set()

    def add(path, *methods):
        endpoints.update((method, path) for method in methods)

    for path in (
        "/health/live",
        "/health/ready",
        "/api/diagnostics",
        "/api/me",
        "/api/auth/csrf",
        "/api/sessions",
        "/api/audit",
        "/api/events",
        "/api/failed-messages",
        "/api/assets/export",
        "/api/telemetry",
        "/api/assets/:id/measurements",
        "/api/integration/assets",
        "/.well-known/openid-configuration",
        "/.well-known/oauth-authorization-server",
        "/oauth2/authorize",
        "/oauth2/jwks",
        "/userinfo",
    ):
        add(path, "GET")
    for action in ("register", "login", "logout", "password", "reset"):
        add("/api/auth/" + action, "POST")
    for path in (
        "/api/districts",
        "/api/members",
        "/api/oidc/clients",
        "/api/telemetry/sources",
        "/api/files",
    ):
        add(path, "GET", "POST")
    add("/api/members/:id", "PUT")
    add("/api/members/:id/reset", "POST")
    add("/api/sessions/:id", "DELETE")
    add("/api/oidc/clients/:id", "DELETE")
    add("/api/files/:id/content", "GET")
    for path in ("/oauth2/token", "/oauth2/revoke", "/api/integration/telemetry"):
        add(path, "POST")
    for kind in (
        "assets",
        "incidents",
        "workorders",
        "switching",
        "topology",
        "planned-outages",
        "shifts",
    ):
        add("/api/" + kind, "GET", "POST")
        if version == "v2" or kind in ("assets", "incidents", "workorders", "switching"):
            add("/api/" + kind + "/:id", "GET")
        if kind in ("assets", "incidents", "switching", "topology"):
            add("/api/" + kind + "/:id", "PUT")
    for kind, action in (
        ("workorders", "actions"),
        ("planned-outages", "actions"),
        ("switching", "actions"),
        ("switching", "approve"),
        ("topology", "publish"),
        ("topology", "impact"),
        ("shifts", "accept"),
    ):
        add("/api/" + kind + "/:id/" + action, "POST")
    if version == "v1":
        add("/oauth2/authorize", "POST")
        add("/oauth2/introspect", "POST")
        add("/userinfo", "POST")
        add("/connect/logout", "GET", "POST")
        # Also detect new explicit Clojure routes instead of silently forgetting them.
        source = ROOT.parents[1] / "services/blackout/v1/src/portal"
        for file in source.rglob("*.clj"):
            text = file.read_text()
            starts = list(re.finditer(r'\["(/(?:api|health|internal)/[^"\s]*)"', text))
            for i, match in enumerate(starts):
                end = starts[i + 1].start() if i + 1 < len(starts) else len(text)
                for method in re.findall(
                    r":(get|post|put|delete|patch)\s+(?=[#({])", text[match.end() : end]
                ):
                    add(match.group(1), method.upper())
    else:
        root = "/api/restoration"
        for kind in ("crews", "vehicles", "materials", "warehouses", "plans"):
            add(root + "/" + kind, "GET", "POST")
            add(root + "/" + kind + "/:id", "GET", "PUT")
        add(root + "/templates", "GET", "POST")
        add(root + "/templates/:id", "GET")
        add(root + "/templates/:id/instantiate", "POST")
        for kind in ("overview", "stock", "ledger", "calendar"):
            add(root + "/" + kind, "GET")
        add(root + "/stock", "POST")
        for action in ("analysis", "report", "export", "approvals/:id"):
            add(root + "/plans/:id/" + action, "GET")
        for action in ("actions", "comments", "tasks", "tasks/:id/actions"):
            add(root + "/plans/:id/" + action, "POST")
        add(root + "/plans/:id/tasks/:id", "PUT", "DELETE")
    # Normal CHECK cannot possess the metrics secret or manufacture a failed job
    # without an internal fault. These must be exercised, but are negative-only.
    negative_only = {("GET", "/internal/metrics"), ("POST", "/api/failed-messages/:id/replay")}
    if version == "v1":
        negative_only.add(("POST", "/oauth2/device_authorization"))
    endpoints -= negative_only
    features = set()
    for path, actions in {
        "/api/workorders/:id/actions": ("accept", "report", "close", "cancel"),
        "/api/switching/:id/actions": ("start", "confirm_step", "cancel"),
        "/api/planned-outages/:id/actions": ("activate", "complete", "cancel"),
        **(
            {
                "/api/restoration/plans/:id/actions": (
                    "submit",
                    "reject",
                    "approve",
                    "reopen",
                    "start",
                    "complete",
                    "cancel",
                ),
                "/api/restoration/plans/:id/tasks/:id/actions": (
                    "start",
                    "progress",
                    "block",
                    "resume",
                    "report",
                    "reject_report",
                    "accept",
                ),
                "/api/restoration/stock": ("receipt", "transfer", "writeoff"),
            }
            if version == "v2"
            else {}
        ),
    }.items():
        features.update((path, "action", action) for action in actions)
    features.update(
        ("/api/assets/:id/measurements", "resolution", value)
        for value in ("raw", "minute", "hour", "auto")
    )
    features.update(
        ("/api/files", "owner_type", value) for value in ("asset", "incident", "workorder")
    )
    features.update(
        ("/oauth2/token", "grant_type", value)
        for value in ("authorization_code", "client_credentials")
    )
    return endpoints, negative_only, features


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("version", choices=("v1", "v2"))
    parser.add_argument("host")
    args = parser.parse_args()
    sys.path.insert(0, str(ROOT / args.version))
    from client import Client
    from checker import check_service
    from gornilo import Verdict

    expected, negative_only, features = inventory(args.version)
    seen, positive, observed_features = set(), set(), set()
    pending = []
    writes = 0
    lock = threading.Lock()
    request = Client.request

    def record(client, method, path, **options):
        nonlocal writes
        result = request(client, method, path, **options)
        key = (method, route(path))
        success = all(200 <= code < 400 for code in options.get("expected", (200,)))
        with lock:
            seen.add(key)
            if success:
                positive.add(key)
                for field in ("action", "resolution", "owner_type", "grant_type"):
                    for container in ("body", "data", "params"):
                        value = options.get(container)
                        if isinstance(value, dict) and field in value:
                            observed_features.add((key[1], field, value[field]))
                if method == "PUT":
                    writes += 1
                    pending.append((client.organization, path, result))
                if method == "GET" and isinstance(result, dict):
                    rows = result.get("items", [result])
                    pending[:] = [
                        (org, target, row)
                        for org, target, row in pending
                        if not (
                            org == client.organization
                            and any(
                                isinstance(actual, dict)
                                and all(actual.get(k) == v and k in actual for k, v in row.items())
                                for actual in rows
                            )
                        )
                    ]
        return result

    started = time.monotonic()
    error = None
    with patch.object(Client, "request", record):
        try:
            verdict = check_service(SimpleNamespace(hostname=args.host))
            if verdict._code != 101:
                error = "CHECK verdict " + str(verdict._code)
        except Verdict as exc:
            error = "CHECK verdict " + str(exc._code) + ": " + exc._public_message
    missing = expected - positive
    missing_negative = negative_only - seen
    missing_features = features - observed_features
    report = {
        "version": args.version,
        "seconds": round(time.monotonic() - started, 3),
        "check_error": error,
        "positive_routes": len(expected & positive),
        "required_positive_routes": len(expected),
        "negative_only_routes": sorted(negative_only),
        "covered_routes": sorted(expected & positive),
        "missing_routes": sorted(missing),
        "missing_negative_routes": sorted(missing_negative),
        "covered_features": sorted(features & observed_features),
        "missing_features": sorted(missing_features),
        "successful_puts": writes,
        "unmirrored_puts": sorted({route(path) for _, path, _ in pending}),
    }
    output = ROOT / args.version / ".artifacts/coverage.json"
    output.parent.mkdir(exist_ok=True)
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return int(bool(error or missing or missing_negative or missing_features or pending))


if __name__ == "__main__":
    sys.exit(main())
