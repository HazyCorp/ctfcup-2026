#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Removes a snapshot of vm"""

import os
import re
import sys
import time
import traceback

import ya_api
from cloud_common import team_snapshots

TEAM = int(sys.argv[1])
VMNUM = int(sys.argv[2])
NAME = sys.argv[3]


def log_stderr(*params):
    print("Team %d:" % TEAM, *params, file=sys.stderr)


def main():
    if not re.fullmatch(r"[0-9a-zA-Z_]{1,64}", NAME):
        print("msg: ERR, name validation error")
        return 1

    if NAME == "init":
        print("msg: ERR, init snapshot is not deletable")
        return 1

    found = [s for s in team_snapshots(ya_api.list_snapshots(), TEAM, VMNUM) if s.get("description") == NAME]
    if not found:
        print("msg:", "no such snapshot")
        return 1
    if len(found) > 1:
        print("msg:", "internal error: too much snapshots")
        return 1

    ya_api.delete_snapshot(found[0]["id"])
    print("msg: OK")
    return 0


if __name__ == "__main__":
    sys.stdout = os.fdopen(1, 'w', 1)
    print("started: %d" % time.time())
    exitcode = 1
    try:
        os.chdir(os.path.dirname(os.path.realpath(__file__)))
        exitcode = main()
    except:
        traceback.print_exc()
    print("exit_code: %d" % exitcode)
    print("finished: %d" % time.time())
