#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Cloud state checker (Yandex Cloud, DNS in DigitalOcean).

Checks if the vm state in db consistent with an actual state; prints only the problems.
"ERROR" — a VM could be reachable from the internet or the game network is wrong.

Recomended to be used by cloud administrators only
"""

import os
import re
import sys
import time
import traceback

import do_dns
import ya_api
from cloud_common import (get_available_services, get_image_name, get_router_name, network_name,
                          route_table_name, router_ip, sg_name, vm_ip)
from do_tokens import DO_TOKENS
from ya_settings import CLOUD_FOR_DNS, DOMAIN, MAX_TEAM_SNAPSHOTS, NAT_GATEWAY

problems = 0


def say(team, *params):
    global problems
    problems += 1
    print("team %s:" % team, *params)


def db_states():
    states = {}
    services = get_available_services()
    for filename in os.listdir("db"):
        m = re.fullmatch(r"team([0-9]+)", filename)
        if not m:
            continue
        team = int(m.group(1))
        try:
            read = lambda name: open("db/%s/%s" % (filename, name)).read().strip()
            states[team] = {"net": read("net_deploy_state"), "team": read("team_state"),
                            "images": {num: read("serv%d_image_deploy_state" % num) for num in services.values()}}
        except FileNotFoundError as e:
            say(team, "failed to load states: %s" % e)
    return states


def main():
    states = db_states()
    visible = set(get_available_services(only="visible").values())
    services = get_available_services()

    instances = {vm["name"]: vm for vm in ya_api.list_instances()}
    folder = {"folderId": ya_api.FOLDER_ID}
    groups = {sg["id"]: sg for sg in ya_api.list_all(ya_api.VPC + "/securityGroups", "securityGroups", folder)}
    nets = {net["name"]: net for net in ya_api.list_all(ya_api.VPC + "/networks", "networks", folder)}
    # names to print; the default group of a network is "<network>-default"
    sgs = {gid: sg["name"] for gid, sg in groups.items()}
    sgs.update({net["defaultSecurityGroupId"]: net["name"] + "-default" for net in nets.values()
                if net.get("defaultSecurityGroupId")})
    rts = {rt["name"]: rt for rt in ya_api.list_all(ya_api.VPC + "/routeTables", "routeTables", folder)}
    gateway = ya_api.find_gateway(NAT_GATEWAY)
    records = do_dns.get_all_domain_records(DO_TOKENS[CLOUD_FOR_DNS], DOMAIN) or []
    known = set()

    # every interface of every VM must have its groups set: without them it gets the default group of its network,
    # in a network that is not of a team (jury) it lets in everything
    for name, vm in instances.items():
        for i, iface in enumerate(vm.get("networkInterfaces", [])):
            if not iface.get("securityGroupIds"):
                say(vm.get("labels", {}).get("team", "-"), "ERROR %s interface %d has no security group (it gets "
                    "the default group of the network)" % (name, i))

    for team in sorted(states):
        st = states[team]
        router = instances.get(get_router_name(team))
        if router:
            known.add(router["name"])

        if st["net"] in ("DO_LAUNCHED", "DNS_REGISTERED", "DO_DEPLOYED"):
            say(team, "intermediate net state: %s" % st["net"])

        if st["net"] == "NOT_STARTED":
            if router:
                say(team, "net state is NOT_STARTED, but the router exists")
        elif not router:
            say(team, "net state is %s, but there is no router" % st["net"])

        net = nets.get(network_name(team))
        closed = net.get("defaultSecurityGroupId") if net else None
        if st["net"] != "NOT_STARTED":
            if not net:
                say(team, "no network %s" % network_name(team))
            elif not closed:
                say(team, "ERROR the network has no default security group (the closed one)")
            else:
                ingress = [r for r in (groups.get(closed) or ya_api.get_security_group(closed)).get("rules", [])
                           if r["direction"] == "INGRESS"]
                if ingress:
                    say(team, "ERROR the default group of the network (closed VMs) lets something in: %s"
                        % [r.get("description") or r.get("cidrBlocks") for r in ingress])
            if router:
                ifaces = [[sgs.get(g, g) for g in i.get("securityGroupIds", [])] for i in router["networkInterfaces"]]
                if ifaces != [[sg_name(team)]] * 2:
                    say(team, "the router's interfaces have groups %s, expected [%s] on both" % (ifaces, sg_name(team)))

        if st["net"] != "NOT_STARTED" and router:
            pub = ya_api.public_ip(router)
            if not pub:
                say(team, "the router has no public address")
            if ya_api.internal_ip(router, 1) != router_ip(team):
                say(team, "the router's eth1 is %s, expected %s" % (ya_api.internal_ip(router, 1), router_ip(team)))
            names = [r for r in records if r["name"] == "team%d" % team and r["type"] == "A"]
            if st["net"] != "DO_LAUNCHED":
                if len(names) != 1:
                    say(team, "%d dns records team%d, expected 1" % (len(names), team))
                elif names[0]["data"] != pub:
                    say(team, "dns team%d.%s is %s, the router is %s" % (team, DOMAIN, names[0]["data"], pub))
            rt = rts.get(route_table_name(team))
            if not rt:
                say(team, "no route table %s" % route_table_name(team))
            else:
                routes = {r["destinationPrefix"]: r.get("nextHopAddress") or r.get("gatewayId")
                          for r in rt.get("staticRoutes", [])}
                want = {"10.60.0.0/14": router_ip(team), "10.80.0.0/14": router_ip(team),
                        "10.10.10.0/24": router_ip(team), "0.0.0.0/0": gateway["id"] if gateway else None}
                if routes != want:
                    say(team, "routes of %s are %s, expected %s" % (rt["name"], routes, want))

        for num, image_state in st["images"].items():
            try:
                name = get_image_name(team, num)
            except Exception as e:
                say(team, "service %s: %s" % (num, e))
                continue
            vm = instances.get(name)
            if vm:
                known.add(name)
            if image_state == "NOT_STARTED":
                if vm:
                    say(team, "service %s is NOT_STARTED, but %s exists" % (num, name))
                continue
            if not vm:
                say(team, "service %s is RUNNING, but there is no vm %s" % (num, name))
                continue
            if ya_api.public_ip(vm):
                say(team, "ERROR %s has a public address %s" % (name, ya_api.public_ip(vm)))
            if ya_api.internal_ip(vm) != vm_ip(team, num):
                say(team, "%s is %s, expected %s" % (name, ya_api.internal_ip(vm), vm_ip(team, num)))
            have = [sgs.get(g, g) for g in vm["networkInterfaces"][0].get("securityGroupIds", [])]
            want = sg_name(team) if num in visible else network_name(team) + "-default"
            if have != [want]:
                say(team, "service %s (%s) has groups %s, expected [%s]" % (num, "visible" if num in visible else
                    "invisible", have, want))

        if st["team"] == "CLOUD" and st["net"] == "NOT_STARTED":
            say(team, "team state is CLOUD, but net state is NOT_STARTED")

    for name, vm in instances.items():
        if re.fullmatch(r"team[0-9]+-.+", name) and name not in known:
            say(vm.get("labels", {}).get("team", "-"), "vm %s is not known to the db (or its service is not in "
                "services.txt)" % name)

    count = {}
    for snap in ya_api.list_snapshots():
        labels = snap.get("labels", {})
        if "team" not in labels:
            continue
        key = (labels["team"], labels.get("vm"))
        count[key] = count.get(key, 0) + 1
        vm_num = int(labels["vm"]) if labels.get("vm", "").isdigit() else None
        owner = get_image_name(int(labels["team"]), vm_num) if vm_num in services.values() else None
        if owner not in instances:
            say(labels["team"], "snapshot %s (%s) of a vm that does not exist" % (snap["name"],
                                                                                 snap.get("description", "")))
    for (team, vm), n in count.items():
        if n > MAX_TEAM_SNAPSHOTS:
            say(team, "vm %s has %d snapshots, the limit is %d" % (vm, n, MAX_TEAM_SNAPSHOTS))

    print("checked: %d teams, %d vms, %s" % (len(states), len(instances),
                                             "no problems" if not problems else "%d problems" % problems))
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
