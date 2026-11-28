#!/usr/bin/python3
# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""Lists all disk snapshots of the folder: id, status, name, team/vm labels, the team's name of it"""

import os
import sys

import ya_api


def main():
    snapshots = sorted(ya_api.list_snapshots(), key=lambda s: s.get("createdAt", ""))
    for s in snapshots:
        labels = s.get("labels", {})
        print(s["id"], s.get("status", "?"), s["name"], "team=%s vm=%s" % (labels.get("team", "-"), labels.get("vm", "-")),
              s.get("description", ""))
    return 0


if __name__ == "__main__":
    os.chdir(os.path.dirname(os.path.realpath(__file__)))
    sys.exit(main())
