#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Opens vm to the game network, implemented as the iptables rule in router"""

import sys
import time
import os
import traceback

import ya_api
import ya_cloud
from cloud_common import call_unitl_zero_exit, get_router_name, SSH_ROUTER_OPTS

TEAM = int(sys.argv[1])
VMNUM = int(sys.argv[2])

ROUTER_VM_NAME = get_router_name(TEAM)

def log_stderr(*params):
    print("Team %d:" % TEAM, *params, file=sys.stderr)


def main():
    net_state = open("db/team%d/net_deploy_state" % TEAM).read().strip()

    if net_state != "READY":
        log_stderr("the network state should be READY")
        return 1

    open_state = open("db/team%d/serv%d_open_state" % (TEAM, VMNUM)).read().strip()

    if open_state == "CLOSED":
    #if True:
        # Try always
        router = ya_cloud.find_one(ROUTER_VM_NAME)
        ip = ya_api.public_ip(router) if router else None
        if ip is None:
            log_stderr("no ip, exiting")
            return 1

        cmd = ["iptables -D FORWARD -i game -d 10.%d.%d.%d -j DROP" % (60+TEAM//256, TEAM%256, VMNUM)]
        ret = call_unitl_zero_exit(["ssh"] + SSH_ROUTER_OPTS + [ip] + cmd)
        if not ret:
            log_stderr("iptables error")
            return 1

        open_state = "OPEN"
        open("db/team%d/serv%d_open_state" % (TEAM, VMNUM), "w").write(open_state)
    
    if open_state == "OPEN":
        print("msg: OK")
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
