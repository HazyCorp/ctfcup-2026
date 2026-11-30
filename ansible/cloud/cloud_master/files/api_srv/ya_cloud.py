"""The network of a team and its VMs in Yandex Cloud, on top of ya_api. Every function is idempotent: it finds what
already exists and creates only the rest, so a script rerun after a failure continues where it stopped."""

import time

import ya_api
from cloud_common import (ext_cidr, ext_subnet_name, get_router_name, network_name, route_table_name, router_ip,
                          router_user_data, sg_name, vm_ip, vm_user_data, vms_cidr, vms_subnet_name)
from ya_settings import DISK_TYPE, NAT_GATEWAY, PLATFORM, ROUTER_IMAGE, SIZES

ANYWHERE = ["0.0.0.0/0"]
GAME_NETS = ["10.60.0.0/14", "10.80.0.0/14", "10.10.10.0/24"]


def _team_rules():
    """The group of the team: both interfaces of the router and the open VMs. One group is enough: the VMs have no
    public address (from the internet only through the router, and the router is the team's), 10.0.0.0/8 reaches the
    router only from the network of the team."""
    r = ya_api.rule
    return [
        r("EGRESS", ANYWHERE, description="anything out"),
        # through the router: the game (10.80.N.1 after the SNAT of the VPN host), the players; the team's own VMs
        r("INGRESS", ["10.0.0.0/8"], description="game network through the router, the network of the team"),
        r("INGRESS", ANYWHERE, "UDP", (30000, 40000), "openvpn of the players (router)"),
        r("INGRESS", ANYWHERE, "TCP", (22, 22), "ssh to the router: teams (password), cloud master (deploy key)"),
        r("INGRESS", ANYWHERE, "ICMP", description="ping"),
    ]


def _closed_rules():
    return [ya_api.rule("EGRESS", ANYWHERE, description="anything out; nothing in: the VM is not given to the team")]


def _is_closed(sg):
    return all(rule["direction"] == "EGRESS" for rule in sg.get("rules", []))


def closed_group(network):
    """The default group of the network (Yandex Cloud creates it with the network and lets in everything by default;
    an interface without a group gets it) with the rules of a closed VM: nothing in. Returns its id."""
    sg_id = network.get("defaultSecurityGroupId")
    for _ in range(10):                      # it may appear a moment after the network
        if sg_id:
            break
        time.sleep(3)
        sg_id = ya_api.get_network(network["id"]).get("defaultSecurityGroupId")
    if not sg_id:
        raise Exception("network %s has no default security group" % network["name"])
    if not _is_closed(ya_api.get_security_group(sg_id)):
        ya_api.set_security_group_rules(sg_id, _closed_rules())
    return sg_id


def team_groups(team):
    """(the group of the team, the closed group) of the existing network of the team, None for what is missing."""
    net = ya_api.find_network(network_name(team))
    sg = ya_api.find_security_group(sg_name(team))
    return (sg["id"] if sg else None), (closed_group(net) if net else None)


def ensure_gateway():
    gw = ya_api.find_gateway(NAT_GATEWAY)
    return gw["id"] if gw else ya_api.create_gateway(NAT_GATEWAY)["id"]


def ensure_team_network(team):
    """The network of the team with subnets, routes and security groups. Returns their ids."""
    gateway_id = ensure_gateway()

    net = ya_api.find_network(network_name(team)) or ya_api.create_network(network_name(team))
    sg = ya_api.find_security_group(sg_name(team)) or ya_api.create_security_group(sg_name(team), net["id"],
                                                                                    _team_rules())
    ids = {"network": net["id"], "sg": sg["id"], "closed_sg": closed_group(net)}

    rt = ya_api.find_route_table(route_table_name(team))
    if not rt:
        routes = [("0.0.0.0/0", {"gatewayId": gateway_id})]
        routes += [(prefix, {"nextHopAddress": router_ip(team)}) for prefix in GAME_NETS]
        rt = ya_api.create_route_table(route_table_name(team), net["id"], routes)
    ids["route_table"] = rt["id"]

    vms = ya_api.find_subnet(vms_subnet_name(team)) or ya_api.create_subnet(
        vms_subnet_name(team), net["id"], vms_cidr(team), rt["id"])
    ext = ya_api.find_subnet(ext_subnet_name(team)) or ya_api.create_subnet(
        ext_subnet_name(team), net["id"], ext_cidr(team))
    ids["vms_subnet"], ids["ext_subnet"] = vms["id"], ext["id"]
    return ids


def delete_team_network(team):
    """Removes the network of the team (its VMs must be deleted before). The NAT gateway is shared and stays."""
    for name in (vms_subnet_name(team), ext_subnet_name(team)):
        subnet = ya_api.find_subnet(name)
        if subnet:
            ya_api.delete_subnet(subnet["id"])
    rt = ya_api.find_route_table(route_table_name(team))
    if rt:
        ya_api.delete_route_table(rt["id"])
    sg = ya_api.find_security_group(sg_name(team))
    if sg:
        ya_api.delete_security_group(sg["id"])     # the default group goes with the network
    net = ya_api.find_network(network_name(team))
    if net:
        ya_api.delete_network(net["id"])


def find_one(name):
    """The instance with this name, None if there is none."""
    found = ya_api.find_instances(name)
    return found[0] if found else None


def create_router(team, ids, pass_hash):
    name = get_router_name(team)
    existing = find_one(name)
    if existing:
        return existing
    size = SIZES["router"]
    return ya_api.create_instance(
        name, size["cores"], size["memory_gb"], size["disk_gb"], image_id=ROUTER_IMAGE,
        interfaces=[
            {"subnet_id": ids["ext_subnet"], "nat": True, "security_group_ids": [ids["sg"]]},
            {"subnet_id": ids["vms_subnet"], "address": router_ip(team), "security_group_ids": [ids["sg"]]},
        ],
        user_data=router_user_data(pass_hash), labels={"team": str(team), "role": "router"},
        platform=PLATFORM, disk_type=DISK_TYPE)


def create_service_vm(team, vm, name, service, image_id, ids, pass_hash, opened=False):
    """A service VM without a public address, closed (the default group of the network) unless opened."""
    existing = find_one(name)
    if existing:
        return existing
    size = SIZES.get(service, SIZES["default"])
    sg = ids["sg"] if opened else ids["closed_sg"]
    return ya_api.create_instance(
        name, size["cores"], size["memory_gb"], size["disk_gb"], image_id=image_id,
        interfaces=[{"subnet_id": ids["vms_subnet"], "address": vm_ip(team, vm), "security_group_ids": [sg]}],
        user_data=vm_user_data(pass_hash), labels={"team": str(team), "vm": str(vm), "role": "service"},
        platform=PLATFORM, disk_type=DISK_TYPE)


def recreate_vm(instance_id, image_id=None, snapshot_id=None):
    """Restore: a boot disk can not be replaced in Yandex Cloud, so the VM is deleted and created again with the
    same name, interfaces (subnet, internal address, security groups), resources, labels and user-data."""
    vm = ya_api.get_instance(instance_id, full=True)
    disk = ya_api.call("GET", "%s/disks/%s" % (ya_api.COMPUTE, vm["bootDisk"]["diskId"]))
    interfaces = []
    for iface in vm["networkInterfaces"]:
        interfaces.append({"subnet_id": iface["subnetId"], "address": iface["primaryV4Address"]["address"],
                           "nat": "oneToOneNat" in iface.get("primaryV4Address", {}),
                           "security_group_ids": iface.get("securityGroupIds", [])})
    if not all(iface["security_group_ids"] for iface in interfaces):
        raise Exception("%s: an interface has no security group, refusing to recreate it open" % vm["name"])
    spec = dict(name=vm["name"], cores=int(vm["resources"]["cores"]),
                memory_gb=int(vm["resources"]["memory"]) // 2**30, disk_gb=-(-int(disk["size"]) // 2**30),
                interfaces=interfaces, user_data=vm.get("metadata", {}).get("user-data", ""),
                labels=vm.get("labels", {}), core_fraction=int(vm["resources"].get("coreFraction", 100)),
                platform=vm.get("platformId", PLATFORM), disk_type=disk.get("typeId", DISK_TYPE))

    ya_api.delete_instance(instance_id)
    return ya_api.create_instance(image_id=image_id, snapshot_id=snapshot_id, **spec)
