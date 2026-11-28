#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Gives the router of the team a new public address and points teamN.<domain> to it. For a router that got an
address blocked somewhere (TSPU in Russia blocks some addresses of Yandex Cloud; check them with
https://cheburcheck.ru/), no need to recreate it.

The VPN configs of the players have the name, not the address: they connect again after the DNS TTL (30 s). The
tunnel of the router to the game goes on (the VPN host takes the new address of its peer). The VMs of the team are
not touched.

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
DNS_NAME = "team%d" % TEAM
ATTEMPTS = 3      # a new address may happen to be the old one


def log_stderr(*params):
    print("Team %d:" % TEAM, *params, file=sys.stderr)


def main():
    net_state = open("db/team%d/net_deploy_state" % TEAM).read().strip()
    if net_state != "READY":
        log_stderr("the network state should be READY, it is %s" % net_state)
        return 1

    router = ya_cloud.find_one(get_router_name(TEAM))
    if not router:
        log_stderr("no router")
        return 1
    internal = ya_api.internal_ip(router, 0)
    old_ip = ya_api.public_ip(router)

    new_ip = old_ip
    for attempt in range(ATTEMPTS):
        if new_ip:          # a rerun after a failure may find the router without a public address
            ya_api.remove_one_to_one_nat(router["id"], 0, internal)
        ya_api.add_one_to_one_nat(router["id"], 0, internal)
        new_ip = ya_api.public_ip(ya_api.get_instance(router["id"]))
        if new_ip and new_ip != old_ip:
            break
        log_stderr("got %s again, attempt %d" % (new_ip, attempt + 1))
    if not new_ip or new_ip == old_ip:
        log_stderr("failed to get a new address")
        return 1

    dns_token = DO_TOKENS[CLOUD_FOR_DNS]
    domain_ids = do_dns.get_domain_ids_by_hostname(dns_token, DNS_NAME, DOMAIN)
    if domain_ids is None:
        log_stderr("failed to get the dns records, %s.%s still points to %s" % (DNS_NAME, DOMAIN, old_ip))
        return 1
    for domain_id in domain_ids:
        do_dns.delete_domain_record(dns_token, domain_id, DOMAIN)
    if not do_dns.create_domain_record(dns_token, DNS_NAME, new_ip, DOMAIN):
        log_stderr("failed to create the dns record %s.%s -> %s" % (DNS_NAME, DOMAIN, new_ip))
        return 1

    print("msg: OK, the router of team %d: %s -> %s, %s.%s points to it" % (TEAM, old_ip, new_ip, DNS_NAME, DOMAIN))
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
