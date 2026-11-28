#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Creates vm instance for a team (Yandex Cloud; DNS in DigitalOcean)"""

import os
import sys
import time
import traceback

import do_dns
import ya_api
import ya_cloud
from cloud_common import (MAX_SERVICE_VM, MIN_SERVICE_VM, SSH_ROUTER_OPTS, call_unitl_zero_exit, get_image_name,
                          get_router_name, get_service_name_by_num, log_progress)
from do_tokens import DO_TOKENS
from ya_settings import CLOUD_FOR_DNS, DOMAIN, VULNIMAGES

TEAM = int(sys.argv[1])
VMNUM = int(sys.argv[2])

ROUTER_VM_NAME = get_router_name(TEAM)
DNS_NAME = "team%d" % TEAM


def log_stderr(*params):
    print("Team %d:" % TEAM, *params, file=sys.stderr)


def router_public_ip():
    router = ya_cloud.find_one(ROUTER_VM_NAME)
    return ya_api.public_ip(router) if router else None


def main():
    net_state = open("db/team%d/net_deploy_state" % TEAM).read().strip()

    dns_token = DO_TOKENS[CLOUD_FOR_DNS]

    log_progress("0%")

    if not MIN_SERVICE_VM <= VMNUM <= MAX_SERVICE_VM:
        print("msg: ERR, service VMs are %d..%d (3 is the router), got %d" % (MIN_SERVICE_VM, MAX_SERVICE_VM, VMNUM))
        return 1

    service_name = get_service_name_by_num(VMNUM)
    if not service_name:
        log_stderr("no such service, please edit services.txt")
        return 1

    if service_name not in VULNIMAGES:
        log_stderr("no image of the service in vulnimages.json")
        return 1

    if net_state == "NOT_STARTED":
        ids = ya_cloud.ensure_team_network(TEAM)
        log_progress("5%")

        pass_hash = open("db/team%d/router_root_passwd_hash.txt" % TEAM).read().strip()
        ya_cloud.create_router(TEAM, ids, pass_hash)

        net_state = "DO_LAUNCHED"
        open("db/team%d/net_deploy_state" % TEAM, "w").write(net_state)

    log_progress("10%")
    ip = None
    if net_state == "DO_LAUNCHED":
        ip = router_public_ip()
        if ip is None:
            log_stderr("no ip, exiting")
            return 1

        log_progress("15%")

        domain_ids = do_dns.get_domain_ids_by_hostname(dns_token, DNS_NAME, DOMAIN)
        if domain_ids is None:
            log_stderr("failed to check if dns exists, exiting")
            return 1

        for domain_id in domain_ids:
            do_dns.delete_domain_record(dns_token, domain_id, DOMAIN)

        log_progress("17%")

        if do_dns.create_domain_record(dns_token, DNS_NAME, ip, DOMAIN):
            net_state = "DNS_REGISTERED"
            open("db/team%d/net_deploy_state" % TEAM, "w").write(net_state)
        else:
            log_stderr("failed to create vm: dns register error")
            return 1

    log_progress("50%")

    if net_state == "DNS_REGISTERED":
        if ip is None:
            ip = router_public_ip()
            if ip is None:
                log_stderr("no ip, exiting")
                return 1

        log_progress("55%")

        # the router boots and runs its user-data (root password, keys, eth1): ssh retries until it is up
        file_from = "db/team%d/server_outside.conf" % TEAM
        file_to = "%s:/etc/openvpn/server_outside_team%d.conf" % (ip, TEAM)
        if not call_unitl_zero_exit(["scp"] + SSH_ROUTER_OPTS + [file_from, file_to]):
            log_stderr("scp to the router failed")
            return 1

        log_progress("57%")

        file_from = "db/team%d/game_network.conf" % TEAM
        file_to = "%s:/etc/openvpn/game_network_team%d.conf" % (ip, TEAM)
        if not call_unitl_zero_exit(["scp"] + SSH_ROUTER_OPTS + [file_from, file_to]):
            log_stderr("scp to the router failed")
            return 1

        log_progress("58%")

        cmd = ["systemctl start openvpn@server_outside_team%d" % TEAM]
        if not call_unitl_zero_exit(["ssh"] + SSH_ROUTER_OPTS + [ip] + cmd):
            log_stderr("start internal tun")
            return 1

        log_progress("62%")

        net_state = "READY"
        open("db/team%d/net_deploy_state" % TEAM, "w").write(net_state)

        cmd = ["systemctl start openvpn@game_network_team%d" % TEAM]
        if not call_unitl_zero_exit(["ssh"] + SSH_ROUTER_OPTS + [ip] + cmd):
            log_stderr("start main game net tun")
            return 1

        team_state = "CLOUD"
        open("db/team%d/team_state" % TEAM, "w").write(team_state)

    log_progress("65%")

    image_state = open("db/team%d/serv%d_image_deploy_state" % (TEAM, VMNUM)).read().strip()

    log_progress("67%")

    if net_state == "READY" and image_state == "NOT_STARTED":
        ids = ya_cloud.ensure_team_network(TEAM)
        pass_hash = open("db/team%d/serv%d_root_passwd_hash.txt" % (TEAM, VMNUM)).read().strip()

        log_progress("69%")

        # created closed (the default group of the network): make_vm_available.py gives it to the team
        ya_cloud.create_service_vm(TEAM, VMNUM, get_image_name(TEAM, VMNUM), service_name,
                                   VULNIMAGES[service_name], ids, pass_hash, opened=False)

        image_state = "RUNNING"
        open("db/team%d/serv%d_image_deploy_state" % (TEAM, VMNUM), "w").write(image_state)

    log_progress("100%")
    return 0


if __name__ == "__main__":
    sys.stdout = os.fdopen(1, 'w', 1)
    print("started: %d" % time.time())
    exitcode = 1
    try:
        os.chdir(os.path.dirname(os.path.realpath(__file__)))
        exitcode = main()

        net_state = open("db/team%d/net_deploy_state" % TEAM).read().strip()
        image_state = open("db/team%d/serv%d_image_deploy_state" % (TEAM, VMNUM)).read().strip()

        log_stderr("NET_STATE:", net_state)
        log_stderr("IMAGE_STATE:", image_state)

        if net_state != "READY":
            print("msg: ERR, failed to set up the network")
        elif image_state != "RUNNING":
            print("msg: ERR, failed to start up the vm")
    except:
        traceback.print_exc()
    print("exit_code: %d" % exitcode)
    print("finished: %d" % time.time())
