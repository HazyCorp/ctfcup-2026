#!/usr/bin/env python3
"""Exercise real checker subprocesses, optionally across one-minute rounds.

Only run against a test instance: this creates persistent accounts/documents.
Reports contain timings and verdicts, never flags or private flag IDs.
"""

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import time

ENTRY = Path(__file__).with_name("checker.py")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host", nargs="?", default="localhost")
    parser.add_argument(
        "--retention",
        type=float,
        default=0,
        help="minimum age in seconds of the first cohort at final GET",
    )
    parser.add_argument("--round-seconds", type=float, default=60)
    parser.add_argument("--workers", type=int, default=5)
    parser.add_argument(
        "--report",
        type=Path,
        default=ENTRY.resolve().parents[3]
        / "services/blackout/v1/.artifacts/checker/integration.json",
    )
    args = parser.parse_args()
    if args.retention < 0 or args.round_seconds <= 0 or args.workers < 1:
        parser.error("invalid retention, round interval or worker count")
    results = []
    records = []

    def call(action, record=None, expected=101):
        command = [sys.executable, str(ENTRY), action, args.host]
        if record:
            command += [record["state"], record["flag"], str(record["place"])]
        started = time.monotonic()
        result = subprocess.run(command, text=True, capture_output=True, check=False, timeout=55)
        elapsed = time.monotonic() - started
        results.append(
            {
                "action": action,
                "place": record["place"] if record else None,
                "code": result.returncode,
                "seconds": round(elapsed, 3),
            }
        )
        if result.returncode != expected:
            # Do not echo subprocess output: PUT output contains passwords.
            raise RuntimeError(
                f"{action} place {record['place'] if record else '-'}: "
                f"expected {expected}, got {result.returncode}"
            )
        return result.stdout.strip()

    def put(place):
        record = {
            "place": place,
            "state": secrets.token_hex(16),
            "flag": secrets.token_hex(15).upper() + "A=",
        }
        record["state"] = call("put", record)
        record["created"] = time.monotonic()
        output = json.loads(record["state"])
        private = json.loads(output["private_content"])
        public = json.loads(output["public_flag_id"])
        assert private["object_id"] == public["id"]
        assert record["flag"] not in record["state"]
        assert private["password"] not in output["public_flag_id"]
        return record

    success = False
    oldest_age = 0
    started = time.monotonic()
    try:
        info = call("info")
        assert info.splitlines()[0] == "vulns: 1:1:1:1:1"
        call("check")
        with ThreadPoolExecutor(max_workers=args.workers) as pool:
            records.extend(pool.map(put, range(1, 6)))
            list(pool.map(lambda row: call("get", row), records))
            # Wrong flags must be CORRUPT, not accepted or CHECKER_ERROR.
            for record in records:
                call("get", {**record, "flag": "Z" * 31 + "="}, expected=102)
            first_cohort_ready = max(row["created"] for row in records)
            deadline = first_cohort_ready + args.retention
            next_round = started + args.round_seconds
            round_number = 1
            print(f"Round {round_number}: {len(records)} flags verified", flush=True)
            while time.monotonic() < deadline:
                wait_until = min(next_round, deadline)
                time.sleep(max(0, wait_until - time.monotonic()))
                if time.monotonic() >= deadline:
                    break
                records.extend(pool.map(put, range(1, 6)))
                list(pool.map(lambda row: call("get", row), records))
                call("check")
                round_number += 1
                print(f"Round {round_number}: {len(records)} flags verified", flush=True)
                next_round += args.round_seconds
                if time.monotonic() >= next_round:
                    raise RuntimeError("Round workload exceeded round interval")
            list(pool.map(lambda row: call("get", row), records))
            oldest_age = time.monotonic() - first_cohort_ready
            assert oldest_age >= args.retention
        success = True
        print(
            f"PASS: {len(records)} flags; first cohort age >= {oldest_age:.1f}s; "
            f"max action {max(r['seconds'] for r in results):.3f}s",
            flush=True,
        )
    finally:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        report = {
            "success": success,
            "flags": len(records),
            "retention_seconds": args.retention,
            "first_cohort_age_seconds": round(oldest_age, 3),
            "round_seconds": args.round_seconds,
            "wall_seconds": round(time.monotonic() - started, 3),
            "actions": results,
        }
        fd = os.open(args.report, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as stream:
            json.dump(report, stream, indent=2)


if __name__ == "__main__":
    main()
