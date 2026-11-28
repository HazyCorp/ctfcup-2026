#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Lists vm snapshots"""

import os
import sys
import time
import traceback

import ya_api
from cloud_common import team_snapshots

TEAM = int(sys.argv[1])
VMNUM = int(sys.argv[2])


def log_stderr(*params):
    print("Team %d:" % TEAM, *params, file=sys.stderr)


def main():
    image_state = open("db/team%d/serv%d_image_deploy_state" % (TEAM, VMNUM)).read().strip()

    if image_state == "NOT_STARTED":
        print("msg: ERR, vm is not started")
        return 1

    if image_state == "RUNNING":
        snapshots = team_snapshots(ya_api.list_snapshots(), TEAM, VMNUM)
        snapshots.sort(key=lambda s: s.get("createdAt", ""))

        print("msg:", "init")
        for snapshot in snapshots:
            status = "" if snapshot.get("status") == "READY" else " (%s)" % snapshot.get("status", "?").lower()
            print("msg:", snapshot.get("description", "?") + status)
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
