"""Requests to the Yandex Cloud API (compute, vpc, operations) for the cloud scripts.

Authentication: the authorized key of a service account (ya_key.json next to this file, created with
`yc iam key create --service-account-name <sa> --output ya_key.json`) is exchanged for an IAM token. The token is
cached per user in db/ (the cloud user runs the console tasks, root runs the scripts of the orgs).

Every mutating call returns an operation; the helpers here wait for it. Yandex Cloud runs at most 15 operations at a
time per folder, so 429 and 5xx answers are retried with a growing pause; other errors raise ApiError.
"""

import json
import os
import sys
import time

import requests

from ya_settings import FOLDER_ID, KEY_FILE, ZONE

COMPUTE = "https://compute.api.cloud.yandex.net/compute/v1"
VPC = "https://vpc.api.cloud.yandex.net/vpc/v1"
OPERATIONS = "https://operation.api.cloud.yandex.net/operations"
IAM_TOKENS = "https://iam.api.cloud.yandex.net/iam/v1/tokens"

HTTP_TIMEOUT = (10, 60)          # connect, read
RETRY_STATUSES = {429, 500, 502, 503, 504}
VERBOSE = True

_token = None


class ApiError(Exception):
    def __init__(self, status, message):
        super().__init__("%s: %s" % (status, message))
        self.status = status
        self.message = message


def log(*params):
    if VERBOSE:
        print(*params, file=sys.stderr)


def _here(*path):
    return os.path.join(os.path.dirname(os.path.realpath(__file__)), *path)


def _token_cache():
    return _here("db", ".ya_iam_token.%d" % os.getuid())


def _new_iam_token():
    import jwt  # PyJWT with cryptography (python3-jwt, python3-cryptography)

    with open(_here(KEY_FILE)) as f:
        key = json.load(f)
    now = int(time.time())
    payload = {"aud": IAM_TOKENS, "iss": key["service_account_id"], "iat": now, "exp": now + 3600}
    signed = jwt.encode(payload, key["private_key"], algorithm="PS256", headers={"kid": key["id"]})
    if isinstance(signed, bytes):
        signed = signed.decode()

    resp = requests.post(IAM_TOKENS, json={"jwt": signed}, timeout=HTTP_TIMEOUT)
    if resp.status_code != 200:
        raise ApiError(resp.status_code, "cannot get an IAM token: %s" % resp.text[:300])
    token = resp.json()["iamToken"]
    # IAM tokens live 12 hours; take a new one well before that
    cached = {"token": token, "until": now + 6 * 3600}
    try:
        fd = os.open(_token_cache(), os.O_CREAT | os.O_WRONLY | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as f:
            json.dump(cached, f)
    except OSError as e:
        log("cannot cache the IAM token: %s" % e)
    return token


def iam_token(refresh=False):
    global _token
    if _token and not refresh:
        return _token
    if not refresh:
        try:
            with open(_token_cache()) as f:
                cached = json.load(f)
            if cached["until"] > time.time() + 300:
                _token = cached["token"]
                return _token
        except (OSError, ValueError, KeyError):
            pass
    _token = _new_iam_token()
    return _token


def call(method, url, body=None, params=None, attempts=8):
    """One API request with retries. Returns the parsed JSON answer ({} for an empty one)."""
    refreshed = False
    pause = 2
    for attempt in range(1, attempts + 1):
        try:
            headers = {"Authorization": "Bearer %s" % iam_token()}
            resp = requests.request(method, url, headers=headers, json=body, params=params, timeout=HTTP_TIMEOUT)
        except requests.RequestException as e:
            if attempt == attempts:
                raise ApiError("network", "%s %s: %s" % (method, url, e))
            log("%s %s: %s, retrying" % (method, url, e))
            time.sleep(pause)
            pause = min(pause * 2, 30)
            continue

        if resp.status_code == 401 and not refreshed:
            refreshed = True
            iam_token(refresh=True)
            continue
        if resp.status_code in RETRY_STATUSES and attempt < attempts:
            log("%s %s: %d %s, retrying" % (method, url, resp.status_code, resp.text[:200]))
            time.sleep(pause)
            pause = min(pause * 2, 30)
            continue
        if not 200 <= resp.status_code < 300:
            try:
                message = resp.json().get("message", resp.text)
            except ValueError:
                message = resp.text
            raise ApiError(resp.status_code, "%s %s: %s" % (method, url, message[:500]))
        return resp.json() if resp.text else {}
    raise ApiError("retries", "%s %s: no successful answer" % (method, url))


def list_all(url, field, params=None):
    """All items of a list method, following nextPageToken."""
    params = dict(params or {})
    params.setdefault("pageSize", 1000)
    items = []
    while True:
        ans = call("GET", url, params=params)
        items += ans.get(field, [])
        token = ans.get("nextPageToken")
        if not token:
            return items
        params["pageToken"] = token


def wait(operation, timeout=900):
    """Waits for an operation, returns its response; raises ApiError if it failed."""
    op = operation
    deadline = time.time() + timeout
    while not op.get("done"):
        if time.time() > deadline:
            raise ApiError("timeout", "operation %s (%s) is not done" % (op.get("id"), op.get("description")))
        time.sleep(2)
        op = call("GET", "%s/%s" % (OPERATIONS, op["id"]))
    if "error" in op:
        err = op["error"]
        raise ApiError(err.get("code"), "operation %s (%s): %s" % (op.get("id"), op.get("description"),
                                                                    err.get("message")))
    return op.get("response", {})


def _folder(params=None):
    return dict(params or {}, folderId=FOLDER_ID)


def _by_name(items, name):
    return [item for item in items if item.get("name") == name]


# ---------------------------------------------------------------- compute: instances

def list_instances():
    return list_all(COMPUTE + "/instances", "instances", _folder())


def find_instances(name):
    """Instances with this exact name (names are unique in a folder, so 0 or 1)."""
    return list_all(COMPUTE + "/instances", "instances", _folder({"filter": 'name="%s"' % name}))


def get_instance(instance_id, full=False):
    return call("GET", "%s/instances/%s" % (COMPUTE, instance_id), params={"view": "FULL"} if full else None)


def create_instance(name, cores, memory_gb, disk_gb, interfaces, user_data, image_id=None, snapshot_id=None,
                    labels=None, core_fraction=100, platform="standard-v3", disk_type="network-ssd"):
    """Creates an instance and waits for it. interfaces: [{"subnet_id", "address" (or None), "nat" (True: a public
    address, or a reserved static public address itself), "security_group_ids"}]. Returns the instance."""
    if bool(image_id) == bool(snapshot_id):
        raise ValueError("create_instance needs exactly one of image_id, snapshot_id")
    disk_spec = {"typeId": disk_type, "size": str(disk_gb * 2**30)}
    disk_spec["imageId" if image_id else "snapshotId"] = image_id or snapshot_id

    nics = []
    for iface in interfaces:
        addr = {}
        if iface.get("address"):
            addr["address"] = iface["address"]
        if iface.get("nat"):
            addr["oneToOneNatSpec"] = {"ipVersion": "IPV4"}
            if isinstance(iface["nat"], str):
                addr["oneToOneNatSpec"]["address"] = iface["nat"]
        nics.append({"subnetId": iface["subnet_id"], "primaryV4AddressSpec": addr,
                     "securityGroupIds": list(iface["security_group_ids"])})

    body = {
        "folderId": FOLDER_ID,
        "name": name,
        "hostname": name,
        "labels": labels or {},
        "zoneId": ZONE,
        "platformId": platform,
        "resourcesSpec": {"memory": str(memory_gb * 2**30), "cores": str(cores), "coreFraction": str(core_fraction)},
        "metadata": {"user-data": user_data},
        "bootDiskSpec": {"autoDelete": True, "diskSpec": disk_spec},
        "networkInterfaceSpecs": nics,
    }
    try:
        resp = wait(call("POST", COMPUTE + "/instances", body))
    except ApiError:
        # the request may have been done even though its answer was lost: an instance with this name means done
        found = find_instances(name)
        if found:
            log("create_instance %s: the instance exists after an error, using it" % name)
            return found[0]
        raise
    return resp


def delete_instance(instance_id):
    wait(call("DELETE", "%s/instances/%s" % (COMPUTE, instance_id)))


def restart_instance(instance_id):
    wait(call("POST", "%s/instances/%s:restart" % (COMPUTE, instance_id)))


def set_security_groups(instance_id, interface_index, security_group_ids):
    """Replaces the security groups of one interface in a single operation (no moment without a group)."""
    body = {"networkInterfaceIndex": str(interface_index), "updateMask": "securityGroupIds",
            "securityGroupIds": list(security_group_ids)}
    wait(call("PATCH", "%s/instances/%s/updateNetworkInterface" % (COMPUTE, instance_id), body))


def remove_one_to_one_nat(instance_id, interface_index, internal_address):
    """Takes the public address off the interface (a dynamic one goes back to the pool)."""
    wait(call("POST", "%s/instances/%s/removeOneToOneNat" % (COMPUTE, instance_id),
              {"networkInterfaceIndex": str(interface_index), "internalAddress": internal_address}))


def add_one_to_one_nat(instance_id, interface_index, internal_address, address=None):
    """A public address for the interface: a new dynamic one, or the reserved static address given."""
    spec = {"ipVersion": "IPV4"}
    if address:
        spec["address"] = address
    wait(call("POST", "%s/instances/%s/addOneToOneNat" % (COMPUTE, instance_id),
              {"networkInterfaceIndex": str(interface_index), "internalAddress": internal_address,
               "oneToOneNatSpec": spec}))


def internal_ip(instance, interface_index=0):
    try:
        return instance["networkInterfaces"][interface_index]["primaryV4Address"]["address"]
    except (KeyError, IndexError):
        return None


def public_ip(instance):
    for iface in instance.get("networkInterfaces", []):
        addr = iface.get("primaryV4Address", {}).get("oneToOneNat", {}).get("address")
        if addr:
            return addr
    return None


# ---------------------------------------------------------------- compute: images, snapshots

def get_image(image_id):
    return call("GET", "%s/images/%s" % (COMPUTE, image_id))


def list_images():
    return list_all(COMPUTE + "/images", "images", _folder())


def latest_image(family, folder_id="standard-images"):
    """The newest image of a family, by default of the public images of Yandex Cloud (ubuntu-2204-lts, ...)."""
    return call("GET", COMPUTE + "/images:latestByFamily", params={"folderId": folder_id, "family": family})


def list_snapshots():
    return list_all(COMPUTE + "/snapshots", "snapshots", _folder())


def create_snapshot(disk_id, name, description="", labels=None, wait_done=False):
    """Starts a snapshot of a disk; with wait_done=False returns as soon as Yandex Cloud accepted it."""
    op = call("POST", COMPUTE + "/snapshots", {"folderId": FOLDER_ID, "diskId": disk_id, "name": name,
                                               "description": description, "labels": labels or {}})
    return wait(op) if wait_done else op


def delete_snapshot(snapshot_id):
    wait(call("DELETE", "%s/snapshots/%s" % (COMPUTE, snapshot_id)))


# ---------------------------------------------------------------- vpc

def find_network(name):
    found = _by_name(list_all(VPC + "/networks", "networks", _folder()), name)
    return found[0] if found else None


def get_network(network_id):
    return call("GET", "%s/networks/%s" % (VPC, network_id))


def create_network(name):
    return wait(call("POST", VPC + "/networks", {"folderId": FOLDER_ID, "name": name}))


def delete_network(network_id):
    wait(call("DELETE", "%s/networks/%s" % (VPC, network_id)))


def list_subnets():
    return list_all(VPC + "/subnets", "subnets", _folder())


def find_subnet(name):
    found = _by_name(list_subnets(), name)
    return found[0] if found else None


def create_subnet(name, network_id, cidr, route_table_id=None):
    body = {"folderId": FOLDER_ID, "name": name, "networkId": network_id, "zoneId": ZONE, "v4CidrBlocks": [cidr]}
    if route_table_id:
        body["routeTableId"] = route_table_id
    return wait(call("POST", VPC + "/subnets", body))


def delete_subnet(subnet_id):
    wait(call("DELETE", "%s/subnets/%s" % (VPC, subnet_id)))


def find_route_table(name):
    found = _by_name(list_all(VPC + "/routeTables", "routeTables", _folder()), name)
    return found[0] if found else None


def create_route_table(name, network_id, routes):
    """routes: [(prefix, {"nextHopAddress": ip} or {"gatewayId": id})]"""
    static = [dict({"destinationPrefix": prefix}, **hop) for prefix, hop in routes]
    return wait(call("POST", VPC + "/routeTables", {"folderId": FOLDER_ID, "name": name, "networkId": network_id,
                                                     "staticRoutes": static}))


def delete_route_table(route_table_id):
    wait(call("DELETE", "%s/routeTables/%s" % (VPC, route_table_id)))


def find_security_group(name):
    found = _by_name(list_all(VPC + "/securityGroups", "securityGroups", _folder()), name)
    return found[0] if found else None


def rule(direction, cidrs, protocol=None, ports=None, description=""):
    """A rule spec: direction INGRESS/EGRESS, cidrs list, protocol "TCP"/"UDP"/"ICMP" or None (any),
    ports (from, to) or None (any)."""
    spec = {"direction": direction, "cidrBlocks": {"v4CidrBlocks": list(cidrs)}, "description": description}
    if protocol:
        spec["protocolName"] = protocol
    if ports:
        spec["ports"] = {"fromPort": str(ports[0]), "toPort": str(ports[1])}
    return spec


def create_security_group(name, network_id, rules, description=""):
    return wait(call("POST", VPC + "/securityGroups", {"folderId": FOLDER_ID, "name": name, "networkId": network_id,
                                                       "description": description, "ruleSpecs": rules}))


def get_security_group(security_group_id):
    return call("GET", "%s/securityGroups/%s" % (VPC, security_group_id))


def set_security_group_rules(security_group_id, rules):
    """Replaces all the rules of the group (the default group of a network too) in one operation."""
    wait(call("PATCH", "%s/securityGroups/%s" % (VPC, security_group_id),
              {"updateMask": "ruleSpecs", "ruleSpecs": rules}))


def delete_security_group(security_group_id):
    wait(call("DELETE", "%s/securityGroups/%s" % (VPC, security_group_id)))


def find_gateway(name):
    found = _by_name(list_all(VPC + "/gateways", "gateways", _folder()), name)
    return found[0] if found else None


def create_gateway(name):
    """A NAT gateway (shared egress): it belongs to the folder, route tables of any network can use it."""
    return wait(call("POST", VPC + "/gateways", {"folderId": FOLDER_ID, "name": name,
                                                 "sharedEgressGatewaySpec": {}}))


def find_address(name):
    found = _by_name(list_all(VPC + "/addresses", "addresses", _folder()), name)
    return found[0] if found else None


def create_address(name, description="", deletion_protection=True):
    """A static public address of the zone (it stays when its VM is deleted). Returns it; the address itself is
    ["externalIpv4Address"]["address"]."""
    return wait(call("POST", VPC + "/addresses", {"folderId": FOLDER_ID, "name": name, "description": description,
                                                  "deletionProtection": deletion_protection,
                                                  "externalIpv4AddressSpec": {"zoneId": ZONE}}))
