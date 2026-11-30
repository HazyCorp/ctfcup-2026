#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Delete the router and the network of the team (subnets, routes, security groups) and its DNS record. The
network can be deleted only without vms, so delete them first (delete_team_instance_vm.py)

Recomended to be used by cloud administrators only
"""

import os
import sys
import time
import traceback

import do_dns
import ya_api
import ya_cloud
from cloud_common import get_router_name
from do_tokens import DO_TOKENS
from ya_settings import CLOUD_FOR_DNS, DOMAIN

TEAM = int(sys.argv[1])
VM_NAME = get_router_name(TEAM)
DNS_NAME = "team%d" % TEAM


def log_stderr(*params):
    print("Team %d:" % TEAM, *params, file=sys.stderr)


def main():
    team_state = open("db/team%d/team_state" % TEAM).read().strip()
    if team_state != "NOT_CLOUD":
        log_stderr("switch team to non cloud first")
        return 1

    net_state = open("db/team%d/net_deploy_state" % TEAM).read().strip()
    dns_token = DO_TOKENS[CLOUD_FOR_DNS]

    if net_state in ("READY", "DO_DEPLOYED", "DNS_REGISTERED"):
        domain_ids = do_dns.get_domain_ids_by_hostname(dns_token, DNS_NAME, DOMAIN, print_warning_on_fail=True)
        if domain_ids is None:
            log_stderr("failed to get domain ids, exiting")
            return 1

        for domain_id in domain_ids:
            if not do_dns.delete_domain_record(dns_token, domain_id, DOMAIN):
                log_stderr("failed to delete domain %d, exiting" % domain_id)
                return 1

        net_state = "DO_LAUNCHED"
        open("db/team%d/net_deploy_state" % TEAM, "w").write(net_state)

    if net_state == "DO_LAUNCHED":
        for vm in ya_api.find_instances(VM_NAME):
            ya_api.delete_instance(vm["id"])

        net_state = "NOT_STARTED"
        open("db/team%d/net_deploy_state" % TEAM, "w").write(net_state)

    if net_state == "NOT_STARTED":
        left = [vm["name"] for vm in ya_api.list_instances() if vm.get("labels", {}).get("team") == str(TEAM)]
        if left:
            log_stderr("the network still has vms, delete them first:", " ".join(left))
            return 1
        ya_cloud.delete_team_network(TEAM)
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
