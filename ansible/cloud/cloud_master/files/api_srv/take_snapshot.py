#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Takes a snapshot of vm"""

import os
import re
import sys
import time
import traceback

import ya_api
from cloud_common import get_image_name, snapshot_labels, snapshot_name, team_snapshots
from ya_settings import MAX_TEAM_SNAPSHOTS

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
        print("msg: ERR, init snapshot can't be overwritten")
        return 1

    image_state = open("db/team%d/serv%d_image_deploy_state" % (TEAM, VMNUM)).read().strip()

    if image_state == "NOT_STARTED":
        print("msg: ERR, vm is not started")
        return 1

    if image_state == "RUNNING":
        vms = ya_api.find_instances(get_image_name(TEAM, VMNUM))
        if not vms:
            log_stderr("failed to find vm")
            return 1

        snapshots = team_snapshots(ya_api.list_snapshots(), TEAM, VMNUM)
        if any(s.get("description") == NAME for s in snapshots):
            print("msg: ERR, snapshot already exists")
            return 1
        if len(snapshots) >= MAX_TEAM_SNAPSHOTS:
            print("msg: ERR, at most %d snapshots, remove one first" % MAX_TEAM_SNAPSHOTS)
            return 1

        ya_api.create_snapshot(vms[0]["bootDisk"]["diskId"], snapshot_name(TEAM, VMNUM, NAME),
                               description=NAME, labels=snapshot_labels(TEAM, VMNUM))

        print("msg: OK, snapshoting is in progress, it takes a few minutes")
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
