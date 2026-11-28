# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Common functions and consts that are often used by other scripts in
this directory"""

import hashlib
import os
import re
import subprocess
import sys
import time

from ya_settings import ADMIN_KEYS_FILE, DEPLOY_KEY_FILE

SSH_OPTS = [
    "-o", "StrictHostKeyChecking=no",
    "-o", "CheckHostIP=no",
    "-o", "NoHostAuthenticationForLocalhost=yes",
    "-o", "BatchMode=yes",
    "-o", "LogLevel=ERROR",
    "-o", "UserKnownHostsFile=/dev/null",
    "-o", "ConnectTimeout=10"
]

# ssh to the team routers (public address) with the deploy key only
SSH_ROUTER_OPTS = SSH_OPTS + [
    "-o", "Port=22",
    "-o", "User=root",
    "-o", "IdentitiesOnly=yes",
    "-o", "IdentityFile=%s" % DEPLOY_KEY_FILE
]

# ---------------------------------------------------------------- addresses and names (Yandex Cloud)
# Yandex Cloud takes the first two addresses of a subnet (.1 gateway, .2 DNS), so the router of team N is 10.6X.Y.3
# and the service VMs are 10.6X.Y.<vm> with vm >= 4. The VMs have no public address: they go to the internet through
# the NAT gateway. The router has two interfaces: eth0 with the public address in the subnet teamN-ext (no default
# route there, otherwise the public address does not work), eth1 = 10.6X.Y.3 in the subnet of the VMs.

ROUTER_VM = 3
MIN_SERVICE_VM = 4
MAX_SERVICE_VM = 126    # the VM subnet is /25, 10.6X.Y.128/25 is the players' VPN on the router


def team_prefix(team):
    """10.6X.Y. of the team"""
    return "10.%d.%d." % (60 + team // 256, team % 256)


def vm_ip(team, vm):
    return team_prefix(team) + str(vm)


def router_ip(team):
    return vm_ip(team, ROUTER_VM)


def vms_cidr(team):
    return team_prefix(team) + "0/25"


def ext_cidr(team):
    return "172.%d.%d.0/28" % (16 + team // 256, team % 256)


def network_name(team):
    return "team%d" % team


def vms_subnet_name(team):
    return "team%d-vms" % team


def ext_subnet_name(team):
    return "team%d-ext" % team


def route_table_name(team):
    return "team%d-vms-routes" % team


# the security group of the team (it lives in the network of the team): both interfaces of the router and the open
# VMs; a closed VM gets the default group of the network (its rules are replaced with "nothing in")
def sg_name(team):
    return "team%d-sg" % team


def get_router_name(team):
    return "team%d-router" % team


# ---------------------------------------------------------------- snapshots
# Yandex Cloud resource names allow only [a-z0-9-], the teams name snapshots with [0-9a-zA-Z_]: the name of the
# snapshot is derived from the team's name, the team's name itself is the description; labels say whose it is.

def snapshot_name(team, vm, name):
    return "team%d-vm%d-%s" % (team, vm, hashlib.sha256(name.encode()).hexdigest()[:16])


def snapshot_labels(team, vm):
    return {"team": str(team), "vm": str(vm)}


def team_snapshots(snapshots, team, vm):
    """Snapshots of the vm of the team from a list of all snapshots."""
    want = snapshot_labels(team, vm)
    return [s for s in snapshots if all(s.get("labels", {}).get(k) == v for k, v in want.items())]


# ---------------------------------------------------------------- user-data

def _keys(*files):
    keys = []
    for name in files:
        with open(name) as f:
            keys += [line.strip() for line in f if line.strip() and not line.startswith("#")]
    return keys


def _user_data(pass_hash, keys, extra=""):
    if not re.fullmatch(r"[$./0-9A-Za-z]+", pass_hash):
        raise Exception("bad password hash")
    for key in keys:
        if not re.fullmatch(r"[a-z0-9-]+ [A-Za-z0-9+/=]+( [^'\n]*)?", key):
            raise Exception("bad ssh key %r" % key[:40])
    lines = ["#!/bin/bash", "usermod -p '%s' root" % pass_hash, "install -d -m 0700 /root/.ssh"]
    for key in keys:
        lines.append("grep -qxF '{0}' /root/.ssh/authorized_keys 2>/dev/null || echo '{0}' >> /root/.ssh/authorized_keys".format(key))
    return "\n".join(lines) + "\n" + extra


def vm_user_data(pass_hash):
    """The service VM: root password of the team, the orgs' keys."""
    return _user_data(pass_hash, _keys(ADMIN_KEYS_FILE))


ROUTER_ETH1 = """
# eth1: the subnet of the VMs (10.6X.Y.3), no default route through it. cloud-init of Yandex Cloud also sends all
# that goes from the address of eth1 to the gateway of the subnet (a rule "from 10.6X.Y.3 lookup 101"): the answers
# of the router itself to the game (ping, ssh of the players to 10.6X.Y.3) would loop back through the route table of
# the subnet and be dropped. The main table is looked up before that rule.
cat > /etc/netplan/60-ctf-eth1.yaml <<'EOF'
network:
  version: 2
  ethernets:
    eth1:
      dhcp4: true
      dhcp4-overrides:
        use-routes: false
        use-dns: false
      routing-policy:
        - to: 0.0.0.0/0
          table: 254
          priority: 100
EOF
chmod 600 /etc/netplan/60-ctf-eth1.yaml
netplan apply
"""


def router_user_data(pass_hash):
    """The team router: root password of the team (teams log in to it), the orgs' keys and the deploy key."""
    return _user_data(pass_hash, _keys(ADMIN_KEYS_FILE, DEPLOY_KEY_FILE + ".pub"), ROUTER_ETH1)


# ---------------------------------------------------------------- misc

def log_progress(*params):
    print("progress:", *params, flush=True)


def call_unitl_zero_exit(params, redirect_out_to_err=True, attempts=60, timeout=10):
    if redirect_out_to_err:
        stdout = sys.stderr
    else:
        stdout = sys.stdout

    for i in range(attempts-1):
        if subprocess.call(params, stdout=stdout) == 0:
            return True
        time.sleep(timeout)
    if subprocess.call(params, stdout=stdout) == 0:
        return True

    return None


def get_available_services(only=None):
    try:
        ret = {}
        for line in open("db/services.txt"):
            line = line.strip()
            m = None
            if only == "visible":
                m = re.fullmatch(r"([0-9a-zA-Z_]+)+\s+(\d+)\s*(?:\+)", line)
            elif only == "invisible":
                m = re.fullmatch(r"([0-9a-zA-Z_]+)+\s+(\d+)\s*(?:\-)", line)
            elif only is None:
                m = re.fullmatch(r"([0-9a-zA-Z_]+)\s+(\d+)\s*(?:\+|\-)", line)
            else:
                raise Exception("Internal error: bad param for get_available_services")

            if not m:
                continue
            vm, vm_number = m.groups()
            ret[vm] = int(vm_number)
        return ret
    except (OSError, ValueError):
        return {}


def get_service_name_by_num(num):
    if list(get_available_services().values()).count(num) != 1:
        return ""

    for k, v in get_available_services().items():
        if v == num:
            return k
    return ""


def get_image_name(team, num):
    if not MIN_SERVICE_VM <= num <= MAX_SERVICE_VM:
        raise Exception("VM number %d: service VMs are %d..%d (3 is the router)" % (num, MIN_SERVICE_VM, MAX_SERVICE_VM))

    service_name = get_service_name_by_num(num)
    if not service_name:
        raise Exception("No service with this num, edit services.txt")

    # the underscore is bad character for image name
    service_name = service_name.replace("_", "-").lower()

    if not re.fullmatch(r"[a-z0-9-]+", service_name):
        raise Exception("Service has bad name")

    return "team%d-%s" % (team, service_name)
