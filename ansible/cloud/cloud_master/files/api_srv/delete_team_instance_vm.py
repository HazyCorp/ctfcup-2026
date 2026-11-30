#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Delete vm image with all snapshots. The network is not deleted.

Recomended to be used by cloud administrators only
"""

import os
import sys
import time
import traceback

import ya_api
from cloud_common import get_image_name, team_snapshots

TEAM = int(sys.argv[1])
VMNUM = int(sys.argv[2])


def log_stderr(*params):
    print("Team %d:" % TEAM, *params, file=sys.stderr)


def main():
    team_state = open("db/team%d/team_state" % TEAM).read().strip()
    if team_state != "NOT_CLOUD":
        log_stderr("switch team to non cloud first")
        return 1

    image_state = open("db/team%d/serv%d_image_deploy_state" % (TEAM, VMNUM)).read().strip()

    if image_state == "RUNNING":
        vms = ya_api.find_instances(get_image_name(TEAM, VMNUM))
        for vm in vms:
            ya_api.delete_instance(vm["id"])

        # snapshots of the team for this vm: a later team with the same number must not see them
        for snapshot in team_snapshots(ya_api.list_snapshots(), TEAM, VMNUM):
            log_stderr("deleting snapshot", snapshot["name"], snapshot.get("description", ""))
            ya_api.delete_snapshot(snapshot["id"])

        image_state = "NOT_STARTED"
        open("db/team%d/serv%d_image_deploy_state" % (TEAM, VMNUM), "w").write(image_state)

    if image_state == "NOT_STARTED":
        return 0
    return 1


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
