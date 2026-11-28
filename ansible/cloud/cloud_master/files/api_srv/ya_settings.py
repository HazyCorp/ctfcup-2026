"""Settings of the cloud in Yandex Cloud. No secrets here: the service account key is ya_key.json next to this file
(on the cloud master only), the DNS token of DigitalOcean (cloud.ctfcup.io stays there) is do_tokens.py."""

import json
import os

SCRIPT_DIR = os.path.dirname(os.path.realpath(__file__))

# images of the service versions: "<service>" (active, new and restored VMs get it) and "<service>_vN" (reference);
# written by the build-service-image workflow, switched by update_service.py
with open(os.path.join(SCRIPT_DIR, "vulnimages.json")) as vulnimages_file:
    VULNIMAGES = json.load(vulnimages_file)

FOLDER_ID = "b1ge0i4gf459qsjae024"   # the folder of the game in Yandex Cloud (devijoe-cloud, folder default)
ZONE = "ru-central1-a"
PLATFORM = "standard-v3"
DISK_TYPE = "network-ssd"
KEY_FILE = "ya_key.json"       # authorized key of the cloud's service account

ROUTER_IMAGE = "fd8va0491q389bqa03ls"   # image of the team router (vuln_images/router/): ctf-router-1795872911
NAT_GATEWAY = "ctf-nat"        # the NAT gateway (folder level) the service VMs go to the internet through

# resources: "default" for service VMs, a service name to override it, "router" for the team router
SIZES = {
    "default": {"cores": 2, "memory_gb": 4, "disk_gb": 30},
    "router": {"cores": 2, "memory_gb": 2, "disk_gb": 15},
}

# snapshots a team may keep per VM: the snapshot quota is one for the whole cloud
MAX_TEAM_SNAPSHOTS = 3

# public keys put into root's authorized_keys: the orgs' keys on every VM, the deploy key also on the routers
# (the cloud manages them over ssh: openvpn, isolate_vm/open_vm)
ADMIN_KEYS_FILE = "admin_keys.pub"
DEPLOY_KEY_FILE = "do_deploy_key"   # private key; the public one is DEPLOY_KEY_FILE + ".pub"

# DNS (DigitalOcean): teamN.<DOMAIN> -> public address of the team router
DOMAIN = "cloud.ctfcup.io"
CLOUD_FOR_DNS = "ctfcup"            # the token name in do_tokens.DO_TOKENS
