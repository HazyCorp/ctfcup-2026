#!/usr/bin/env python3
"""In-game update of a service to a new version, for all teams at once.

  ./update_service.py prepare example2 v2   # pause, switch checker and image, rebuild VMs, wait until all up
  ./update_service.py open example2         # resume checks and flag acceptance for everyone at the same moment
  ./update_service.py status example2

prepare (all checks first: vN checker in the repo and in the worker image, image <src>_<vN> exists):
  1. pause the service in the checksystem (ts_start in the future): checks give 111, its flags are not accepted;
  2. wait for a paused round and an empty check queue;
  3. close the service VMs for other teams: iptables on the VPN host rejects everything to 10.60.N.<vm> except
     the jury net; the owners still reach their VM (through their router), so they can patch the new version;
  4. active image of the service in vulnimages.json := <src>_<vN> (live on the cloud master and in this repo);
  5. restore (recreate) the service VM of every team from that image (restore_vm_from_snapshot.py N <vm> init),
     RESTORE_PARALLEL at a time;
  6. one transaction: expire the service's live flags, set the checker path to checkers/<src>/<vN>/checker.py;
  7. wait until the vN checker gives 101 on every team (run in a checker worker container, as in the game).
open: remove the closing rules and unpause, right after each other — every team is reachable and scorable on the
new version from the same moment.

Retry for some teams: `restore <service> --teams 3,7`, then `wait <service> <vN>`.

Runs from the repo on the orgs' machine over ssh as root to cs-db, a checker host and the cloud master
(addresses from ansible/cs/inventory.cfg and ansible/cloud/inventory.cfg). <src> and the VM number of a
service come from ansible/cs/group_vars/cs.yml (cs_services: path checkers/<src>/..., vm). Keys of
vulnimages.json use the cloud's names, "-" replaced by "_" (as the build-service-image workflow writes them):
image radio-service v2 -> radio_service_v2, the active image of the service radio-service -> radio_service.
After `prepare`, commit ansible/cloud/cloud_master/files/api_srv/vulnimages.json.
"""
import argparse
import json
import re
import subprocess
import sys
import time
from pathlib import Path

import yaml

HERE = Path(__file__).resolve().parent
REPO = HERE.parent
VULNIMAGES = HERE / "cloud/cloud_master/files/api_srv/vulnimages.json"
RESTORE_PARALLEL = 6     # restores at a time (Yandex Cloud: at most 15 operations per folder)
CLOUD_BACKEND = "/cloud/backend"
WORKER = "cs_checker_worker_1"
OK = 101


def log(*args):
    print(time.strftime("%H:%M:%S", time.gmtime()), *args, flush=True)   # UTC, as the board and the database


def die(msg):
    log("ERROR:", msg)
    sys.exit(1)


def inventory(path):
    """{group: [ansible_host, ...]} from an ini inventory."""
    groups, group = {}, None
    for line in (HERE / path).read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("["):
            group = line.strip("[]")
            continue
        m = re.search(r"ansible_host=(\S+)", line)
        if m and group:
            groups.setdefault(group, []).append(m.group(1))
    return groups


CS_HOSTS = inventory("cs/inventory.cfg")
DB_HOST = CS_HOSTS["db"][0]
CHECKER_HOST = CS_HOSTS["checkers"][0]
CLOUD_HOST = inventory("cloud/inventory.cfg")["cloud_master"][0]
VPN_HOST = inventory("vpn/inventory.cfg")["vpn"][0]
JURY_NET = "10.10.10.0/24"   # checkers, watcher, monitoring: they keep access to a closed service


def ssh(host, command, input=None):
    r = subprocess.run(["ssh", "-o", "ServerAliveInterval=30", f"root@{host}", command],
                       input=input, capture_output=True, text=True)
    if r.returncode != 0:
        die(f"ssh {host}: {command[:80]}…: exit {r.returncode}: {r.stderr.strip()[-300:]}")
    return r.stdout


def sql(query):
    out = ssh(DB_HOST, "cd / && sudo -u postgres psql -d cs -At -F '|' -v ON_ERROR_STOP=1", input=query)
    return [line.split("|") for line in out.splitlines() if line]


def service_config(name):
    cfg = yaml.safe_load((HERE / "cs/group_vars/cs.yml").read_text())
    for s in cfg["cs_services"]:
        if s["name"] == name:
            m = re.fullmatch(r"checkers/([^/]+)/[^/]+/[^/]+", s["path"])
            if not m:
                die(f"can't get the source dir from path {s['path']!r}")
            return {"vm": int(s["vm"]), "src": m.group(1)}
    die(f"no service {name!r} in cs/group_vars/cs.yml")


def service_row(name):
    rows = sql(f"select id, path, coalesce(ts_start::text, '') from services where name = '{name}'")
    if not rows:
        die(f"no service {name!r} in the checksystem")
    sid, path, ts_start = rows[0]
    return int(sid), path, ts_start


def teams():
    """[(id, ip_prefix)]"""
    rows = sql("select id, coalesce(details->>'ip_prefix', '10.60.' || id || '.') from teams order by id")
    return [(int(i), p) for i, p in rows]


def parse_teams(arg, all_teams):
    if not arg:
        return all_teams
    want = {int(x) for x in arg.split(",")}
    return [t for t in all_teams if t[0] in want]


def check_all(src, version, vm, team_list):
    """{team_id: exit code of `<vN checker> check`} — in a checker worker container, in parallel."""
    path = f"checkers/{src}/{version}/checker.py"
    script = " ".join(
        f'( docker exec {WORKER} timeout 60 ./{path} check {prefix}{vm} >/dev/null 2>&1; echo "{tid} $?" ) &'
        for tid, prefix in team_list) + " wait"
    codes = {}
    for line in ssh(CHECKER_HOST, script).splitlines():
        tid, rc = line.split()
        codes[int(tid)] = int(rc)
    return codes


def wait_ready(src, version, vm, team_list, timeout):
    log(f"waiting until the {version} checker gives {OK} on all {len(team_list)} teams (up to {timeout} s)")
    deadline, codes = time.time() + timeout, {}
    while True:
        codes = check_all(src, version, vm, team_list)
        ready = sorted(t for t, rc in codes.items() if rc == OK)
        log(f"ready {len(ready)}/{len(team_list)}" + ("" if len(ready) == len(team_list) else
            "; not yet: " + " ".join(f"{t}({rc})" for t, rc in sorted(codes.items()) if rc != OK)))
        if len(ready) == len(team_list) or time.time() > deadline:
            return [t for t, rc in codes.items() if rc != OK]
        time.sleep(15)


def set_active_image(service, image_key, dry_run):
    """vulnimages.json: service := image_key, live on the cloud master and in the repo."""
    live = json.loads(ssh(CLOUD_HOST, f"cat {CLOUD_BACKEND}/vulnimages.json"))
    if image_key not in live:
        die(f"no image {image_key!r} in the live vulnimages.json — build it first (build-service-image workflow)")
    log(f"active image {service}: {live.get(service)} -> {live[image_key]} ({image_key})")
    if dry_run:
        return
    code = (f"import json; p = 'vulnimages.json'; d = json.load(open(p)); d[{service!r}] = d[{image_key!r}]; "
            "open(p, 'w').write(json.dumps(d, indent=4, sort_keys=True) + '\\n')")
    ssh(CLOUD_HOST, f"cd {CLOUD_BACKEND} && python3 -c \"{code}\"")
    local = json.loads(VULNIMAGES.read_text())
    local[service] = live[image_key]
    VULNIMAGES.write_text(json.dumps(local, indent=4, sort_keys=True) + "\n")


# Closing on the VPN host: all traffic between teams goes through it, the jury's comes from JURY_NET, and a team
# reaches its own VMs through its router (players' VPN), not through the VPN host — so the owners can patch.
def fw_rule(service, ip):
    return f"! -s {JURY_NET} -d {ip} -m comment --comment update-{service} -j REJECT"


def fw_count(service):
    return int(ssh(VPN_HOST, f"iptables -S FORWARD | grep -c -e '--comment update-{service} ' || true").strip() or 0)


def close_service(service, vm, team_list, dry_run):
    log(f"close VM {vm} of {len(team_list)} teams for other teams (iptables on the VPN host, jury keeps access)")
    if dry_run:
        return
    ssh(VPN_HOST, "; ".join(
        f"iptables -C FORWARD {fw_rule(service, prefix + str(vm))} 2>/dev/null || "
        f"iptables -I FORWARD 1 {fw_rule(service, prefix + str(vm))}" for _, prefix in team_list))
    log(f"closing rules on the VPN host: {fw_count(service)}")


def open_service_network(service):
    ssh(VPN_HOST, f"iptables -S FORWARD | grep -e '--comment update-{service} ' | sed 's/^-A /-D /' "
                  f"| while read -r r; do iptables $r; done")
    left = fw_count(service)
    if left:
        die(f"{left} closing rules of {service} are still on the VPN host")


def restore(vm, team_list, dry_run):
    log(f"restoring VM {vm} of teams {' '.join(str(t) for t, _ in team_list)}, {RESTORE_PARALLEL} at a time")
    if dry_run:
        return []
    # a restore in Yandex Cloud recreates the VM (delete + create, two operations); the folder runs at most 15
    # operations at a time, so not all the teams at once (ya_api retries the rest, but slower)
    teams_arg = " ".join(str(tid) for tid, _ in team_list)
    script = (f"cd {CLOUD_BACKEND} || exit 1; printf '%s\\n' {teams_arg} | xargs -P {RESTORE_PARALLEL} -I{{}} sh -c "
              f"'echo \"{{}} $(./restore_vm_from_snapshot.py {{}} {vm} init 2>&1 | grep -vE \"^(started|finished):\" "
              f"| tail -3 | tr \"\\n\" \" \")\"'")
    failed = []
    for line in ssh(CLOUD_HOST, script).splitlines():
        tid, _, rest = line.partition(" ")
        if "exit_code: 0" not in rest:
            failed.append(int(tid))
            log(f"team {tid}: restore failed: {rest.strip()}")
    return failed


def cmd_prepare(a):
    if not re.fullmatch(r"v[0-9]+", a.version):
        die("version must be vN")
    cfg = service_config(a.service)
    src, vm = cfg["src"], cfg["vm"]
    path = f"checkers/{src}/{a.version}/checker.py"
    if not (REPO / path).is_file():
        die(f"no {path} in the repo")
    ssh(CHECKER_HOST, f"docker exec {WORKER} test -f {path} || {{ echo 'no {path} in the checker image (run cs.yaml + cs-start.yaml)' >&2; exit 1; }}")
    # vulnimages.json keys use the cloud's names: "-" -> "_" (services.txt allows only [0-9a-zA-Z_])
    image_key = f"{src.replace('-', '_')}_{a.version}"
    if image_key not in json.loads(ssh(CLOUD_HOST, f"cat {CLOUD_BACKEND}/vulnimages.json")):
        die(f"no image {image_key!r} in the live vulnimages.json — build it first (build-service-image workflow)")
    sid, cur_path, ts_start = service_row(a.service)
    team_list = parse_teams(a.teams, teams())
    log(f"service {a.service} (id {sid}, VM {vm}, src {src}): {cur_path} -> {path}; teams: {len(team_list)}")
    if not a.yes and not a.dry_run:
        if input(f"Pause {a.service}, expire its flags, rebuild its VMs of {len(team_list)} teams? [y/N] ").lower() != "y":
            die("cancelled")

    log("pause")
    if not a.dry_run:
        sql(f"update services set ts_start = now() + interval '1 day' where id = {sid}")
        log("waiting for a paused round and an empty check queue")
        for _ in range(60):
            rnd, paused, queue = sql(
                f"select r, (select count(*) from runs where service_id = {sid} and round = r and status = 111),"
                f" (select count(*) from minion_jobs where task = 'check' and state in ('inactive', 'active'))"
                f" from (select max(n) as r from rounds) x")[0]
            if int(paused) >= len(team_list) and int(queue) == 0:
                break
            time.sleep(5)
        else:
            die(f"no paused round after 5 minutes (round {rnd}: paused {paused}, queue {queue}); still paused")
        log(f"round {rnd}: paused")

    # before the new VMs exist: nobody but the owner and the jury reaches them until `open`
    close_service(a.service, vm, team_list, a.dry_run)
    set_active_image(a.service.replace("-", "_"), image_key, a.dry_run)
    failed = restore(vm, team_list, a.dry_run)

    # Only now, when the old data is going away. While paused, the service's flags are not accepted anyway
    # ("Denied: service inactive"); after `open` the old ones must be expired, or get would ask the rebuilt
    # VMs for them (102) and they could be submitted again.
    log(f"expire live flags of {a.service}, checker -> {path}")
    if a.dry_run:
        return
    sql(f"begin; update flags set expired = true where service_id = {sid} and not expired;"
        f" update services set path = '{path}' where id = {sid}; commit;")
    not_ready = wait_ready(src, a.version, vm, [t for t in team_list if t[0] not in failed], a.timeout)
    bad = sorted(set(failed) | set(not_ready))
    if bad:
        log(f"NOT READY: teams {' '.join(map(str, bad))} — still paused. Retry: "
            f"./update_service.py restore {a.service} --teams {','.join(map(str, bad))}; "
            f"./update_service.py wait {a.service} {a.version}")
        sys.exit(1)
    log(f"all teams are up with {a.version}; closed for other teams, owners can patch. "
        f"Open: ./update_service.py open {a.service}")
    log("commit ansible/cloud/cloud_master/files/api_srv/vulnimages.json")


def cmd_restore(a):
    cfg = service_config(a.service)
    team_list = parse_teams(a.teams, teams())
    sys.exit(1 if restore(cfg["vm"], team_list, False) else 0)


def cmd_wait(a):
    cfg = service_config(a.service)
    team_list = parse_teams(a.teams, teams())
    bad = wait_ready(cfg["src"], a.version, cfg["vm"], team_list, a.timeout)
    sys.exit(1 if bad else 0)


def cmd_open(a):
    sid, path, ts_start = service_row(a.service)
    log(f"open {a.service} ({path}), was ts_start = {ts_start or 'none'}; closing rules: {fw_count(a.service)}")
    # network and the checksystem one right after another: other teams reach it and score on it from one moment
    open_service_network(a.service)
    sql(f"update services set ts_start = now() where id = {sid}")
    start = int(sql("select max(n) from rounds")[0][0])
    n_teams = len(teams())
    log(f"resumed from round {start + 1}; waiting for its checks")
    for _ in range(60):
        rows = sql(f"select team_id, status from runs where service_id = {sid} and round > {start} "
                   f"and round = (select max(round) from runs where service_id = {sid}) order by team_id")
        if rows and len(rows) >= n_teams:
            bad = [f"{t}({s})" for t, s in rows if int(s) != OK]
            log("first round after open: " + ("all 101" if not bad else "not 101: " + " ".join(bad)))
            return
        time.sleep(5)
    log("no checks of the service after 5 minutes — look at the board")


def cmd_status(a):
    sid, path, ts_start = service_row(a.service)
    paused = sql(f"select coalesce(ts_start > now(), false) from services where id = {sid}")[0][0] == "t"
    closed = fw_count(a.service)
    log(f"{a.service} (id {sid}): {path}; {'PAUSED until ' + ts_start if paused else 'active'}; "
        f"{'CLOSED for other teams (' + str(closed) + ' rules on the VPN host)' if closed else 'open in the network'}")
    for rnd, statuses in sql(f"select round, string_agg(team_id || '=' || status, ' ' order by team_id) from runs "
                             f"where service_id = {sid} group by round order by round desc limit 5"):
        print(f"  round {rnd}: {statuses}")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("prepare", help="pause, switch, rebuild VMs, wait until all up")
    p.add_argument("service"); p.add_argument("version")
    p.add_argument("--teams", help="only these team ids, comma-separated (default: all)")
    p.add_argument("--timeout", type=int, default=900, help="seconds to wait for the services (default 900)")
    p.add_argument("--yes", action="store_true", help="don't ask for confirmation")
    p.add_argument("--dry-run", action="store_true", help="only show what would be done")
    p.set_defaults(func=cmd_prepare)
    p = sub.add_parser("restore", help="restore the service VM of some teams from the active image")
    p.add_argument("service"); p.add_argument("--teams", required=True)
    p.set_defaults(func=cmd_restore)
    p = sub.add_parser("wait", help="wait until the vN checker gives 101 on all (or given) teams")
    p.add_argument("service"); p.add_argument("version"); p.add_argument("--teams")
    p.add_argument("--timeout", type=int, default=900)
    p.set_defaults(func=cmd_wait)
    p = sub.add_parser("open", help="resume checks and flag acceptance of the service")
    p.add_argument("service")
    p.set_defaults(func=cmd_open)
    p = sub.add_parser("status", help="pause state and last rounds of the service")
    p.add_argument("service")
    p.set_defaults(func=cmd_status)
    a = ap.parse_args()
    a.func(a)


if __name__ == "__main__":
    main()
