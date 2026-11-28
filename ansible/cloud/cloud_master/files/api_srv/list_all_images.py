#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Lists the images of the folder (service versions, the router) and what vulnimages.json points to"""

import os
import sys

import ya_api
from ya_settings import ROUTER_IMAGE, VULNIMAGES


def main():
    used = {}
    for key, image_id in VULNIMAGES.items():
        used.setdefault(image_id, []).append(key)
    used.setdefault(ROUTER_IMAGE, []).append("ROUTER_IMAGE")

    for image in sorted(ya_api.list_images(), key=lambda i: i.get("createdAt", "")):
        print(image["id"], image.get("status", "?"), image["name"], image.get("family", "-"),
              "%d GB" % (int(image.get("minDiskSize", 0)) // 2**30), " ".join(used.get(image["id"], [])))
    return 0


if __name__ == "__main__":
    os.chdir(os.path.dirname(os.path.realpath(__file__)))
    sys.exit(main())
