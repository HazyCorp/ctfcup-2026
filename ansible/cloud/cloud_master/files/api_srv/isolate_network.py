#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Disconnects vm network from the game network"""

import sys
import time
import os
import traceback

import ya_api
import ya_cloud
from cloud_common import call_unitl_zero_exit, get_router_name, SSH_ROUTER_OPTS

TEAM = int(sys.argv[1])
ROUTER_VM_NAME = get_router_name(TEAM)

def log_stderr(*params):
    print("Team %d:" % TEAM, *params, file=sys.stderr)


def main():
    net_state = open("db/team%d/net_deploy_state" % TEAM).read().strip()

    if net_state != "READY":
        log_stderr("the network state should be READY")
        return 1

    team_state = open("db/team%d/team_state" % TEAM).read().strip()

    ip = None

    if team_state == "CLOUD":
        router = ya_cloud.find_one(ROUTER_VM_NAME)
        ip = ya_api.public_ip(router) if router else None
        if ip is None:
            log_stderr("no ip, exiting")
            return 1

        cmd = ["systemctl stop openvpn@game_network_team%d" % TEAM]
        ret = call_unitl_zero_exit(["ssh"] + SSH_ROUTER_OPTS + [ip] + cmd)
        if not ret:
            log_stderr("stop main game net tun")
            return 1

        team_state = "MIDDLE_STATE"
        open("db/team%d/team_state" % TEAM, "w").write(team_state)

    if team_state == "MIDDLE_STATE":
        team_state = "NOT_CLOUD"
        open("db/team%d/team_state" % TEAM, "w").write(team_state)

    if team_state == "NOT_CLOUD":
        print("msg: OK, your network have been disconnected from a game network")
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
