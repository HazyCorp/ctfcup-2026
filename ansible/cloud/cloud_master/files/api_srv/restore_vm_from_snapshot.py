#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Restores vm from snapshot. In Yandex Cloud a boot disk can not be replaced, so the VM is recreated with the same
name, internal address, security group and user-data: from the image of the active version of the service for
"init", from the team's snapshot otherwise."""

import os
import re
import sys
import time
import traceback

import ya_api
import ya_cloud
from cloud_common import get_image_name, get_service_name_by_num, team_snapshots
from ya_settings import VULNIMAGES

TEAM = int(sys.argv[1])
VMNUM = int(sys.argv[2])
NAME = sys.argv[3]


def log_stderr(*params):
    print("Team %d:" % TEAM, *params, file=sys.stderr)


def main():
    if not re.fullmatch(r"[0-9a-zA-Z_]{1,64}", NAME):
        print("msg: ERR, name validation error")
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

        image_id = snapshot_id = None
        if NAME == "init":
            service_name = get_service_name_by_num(VMNUM)
            if not service_name:
                print("msg:", "internal error: service is not open")
                return 1
            if service_name not in VULNIMAGES:
                print("msg:", "internal error: no such service")
                return 1
            image_id = VULNIMAGES[service_name]
        else:
            found = [s for s in team_snapshots(ya_api.list_snapshots(), TEAM, VMNUM) if s.get("description") == NAME]
            if not found:
                print("msg:", "no such snapshot")
                return 1
            if len(found) > 1:
                print("msg:", "internal error: too much snapshots")
                return 1
            if found[0].get("status") != "READY":
                print("msg:", "ERR, the snapshot is not ready yet (%s)" % found[0].get("status", "?").lower())
                return 1
            snapshot_id = found[0]["id"]

        ya_cloud.recreate_vm(vms[0]["id"], image_id=image_id, snapshot_id=snapshot_id)

        print("msg:", "restored, the vm is booting, it takes about a minute")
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
