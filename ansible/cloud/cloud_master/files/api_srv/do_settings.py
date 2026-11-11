import json
import os

SCRIPT_DIR = os.path.dirname(os.path.realpath(__file__))
with open(os.path.join(SCRIPT_DIR, "do_vulnimages.json")) as vulnimages_file:
    vulnimages = json.load(vulnimages_file)

CLOUD_FOR_NEW_VMS = "ctfcup"
CLOUD_FOR_DNS = "ctfcup"
DOMAIN = "cloud.ctfcup.io"

CLOUDS = {
    "ctfcup": {
        "region": "ams3",
        "router_image": 254166077,
        "router_ssh_keys": [40384222, 60725342],
        "vulnimages": vulnimages,
        "vulnimage_ssh_keys": [40384222],
        "sizes": {
            "default": "s-2vcpu-4gb",
            "router": "s-2vcpu-4gb",
            "empty": "s-8vcpu-16gb",
            "p0ck37": "c-4"
        }
    },
    "bay": {
        "router_image": 0,
        "vulnimages": {3: 0},
        "ssh_keys": [0, 0]
    }
}

DO_SSH_ID_FILE = "do_deploy_key"

