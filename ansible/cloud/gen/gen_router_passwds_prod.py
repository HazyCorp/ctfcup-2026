#!/usr/bin/python3
# Root passwords of the team routers (teams log in to their router with them).
# Idempotent: existing passwords are kept, so it can be run on an already generated and deployed state.
# Writes passwds_prod/teamN_router_root_passwd.txt and router_root_passwd.txt + router_root_passwd_hash.txt
# into the team state: db_prod (made by init_teams_prod.py) and ../cloud_master/files/api_srv/db_init_state_prod

import sys
import os
import secrets
import crypt

N = 32

def genpass(n=12):
 abc = "abcdefgkmnrtxyzABCDEFGKMNRTXYZ23456789"
 return "".join([secrets.choice(abc) for i in range(n)])

os.chdir(os.path.dirname(os.path.realpath(__file__)))

STATE_DIRS = [d for d in ["db_prod", "../cloud_master/files/api_srv/db_init_state_prod"] if os.path.isdir(d)]
if not STATE_DIRS:
    print("No team state, run init_teams_prod.py first")
    sys.exit(1)

os.makedirs("passwds_prod", exist_ok=True)

for t in range(1, N):
    passwd_filename = "passwds_prod/team%d_router_root_passwd.txt" % t
    if not os.path.exists(passwd_filename):
        open(passwd_filename, "w").write(genpass() + "\n")
    passwd = open(passwd_filename).read().strip()

    for state_dir in STATE_DIRS:
        team_dir = "%s/team%d" % (state_dir, t)
        if not os.path.isdir(team_dir):
            continue
        copy_filename = team_dir + "/router_root_passwd.txt"
        hash_filename = team_dir + "/router_root_passwd_hash.txt"
        if os.path.exists(copy_filename) and open(copy_filename).read().strip() == passwd and os.path.exists(hash_filename):
            continue
        open(copy_filename, "w").write(passwd + "\n")
        open(hash_filename, "w").write(crypt.crypt(passwd, crypt.METHOD_SHA512) + "\n")
