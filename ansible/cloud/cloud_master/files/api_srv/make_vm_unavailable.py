#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Isolates vm from all participants: the security group of the VM becomes the default group of the network
(nothing in) instead of the group of the team, in one operation. Intended to run by orgs."""

import os
import sys
import time
import traceback

import ya_api
import ya_cloud
from cloud_common import get_image_name

TEAM = int(sys.argv[1])
VMNUM = int(sys.argv[2])


def log_stderr(*params):
    print("Team %d:" % TEAM, *params, file=sys.stderr)


def main():
    net_state = open("db/team%d/net_deploy_state" % TEAM).read().strip()
    if net_state != "READY":
        log_stderr("the network state should be READY")
        return 1

    image_state = open("db/team%d/serv%d_image_deploy_state" % (TEAM, VMNUM)).read().strip()
    if image_state != "RUNNING":
        log_stderr("the image state should be RUNNING")
        return 1

    vms = ya_api.find_instances(get_image_name(TEAM, VMNUM))
    _, sg = ya_cloud.team_groups(TEAM)            # the closed one
    if not vms or not sg:
        log_stderr("no vm or no security group")
        return 1

    ya_api.set_security_groups(vms[0]["id"], 0, [sg])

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
