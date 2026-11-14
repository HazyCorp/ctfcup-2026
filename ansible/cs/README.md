# Checksystem

[HackerDom/checksystem](https://github.com/HackerDom/checksystem) for ctfcup: the image is built on every host
(base image + our patches + `c_s.conf` + all checkers from `../../checkers`), no registry.

## Hosts (inventory.cfg)

| Group | Host | What runs there |
|---|---|---|
| `master` | cs-master, 10.10.10.10 | nginx (scoreboard on `/`, API, `PUT /flags` for teams), web, manager, default worker (scoreboard), watcher |
| `db` | cs-db, 10.10.10.9 | PostgreSQL 14 (primary) |
| `flags` | cs-db | hypnotoad accepting flags (nginx on the master proxies `/flags` here) |
| `checkers` | cs-checkers-1, -2 | Minion workers of the queue `checker` |
| `db_backup` | db-backup, 10.10.10.11 | streaming replica of the database + dumps every 5 minutes |

Settings — `group_vars/cs.yml` (teams, services, scoring, workers, database, backups). Secrets are generated on the
first run into `credentials/` (not in git): database passwords (`pg_pass`, `pg_replication_pass`, `pg_monitoring_pass`),
`flags_secret`, `admin_pass` (`/admin`, user `admin`), `team_tokens/<id>`.

## Deployment

```
ansible-playbook cs.yaml                               # image, database, nginx, routes, backup host
ansible-playbook cs-init.yaml -e cs_init_confirm=yes   # DROPS THE DATABASE and creates it from c_s.conf (only before the game)
ansible-playbook cs-start.yaml                         # starts / recreates the processes
ansible-playbook cs-stop.yaml                          # stops them, the data stays
```
After changes of checkers, settings or patches: `cs.yaml` + `cs-start.yaml`. `cs-start.yaml` recreates the containers
with a new image: run it in the middle of a round when the `checker` queue is empty, otherwise the checks running at
that moment get no result (status 110). Teams and services are written to the database only by `cs-init.yaml`.

Set `cs_time` (game periods) for the game: without it the game is endless and flags live only 1–2 rounds.

## The image

- `cs_image/templates/Dockerfile.j2`: system packages (`cs_checkers_apt_packages`), python packages
  (`cs_checkers_pip_packages` + `requirements.txt` of every checker, before the code of the checkers), patches, config,
  checkers. `cs_base_image` is pinned by digest (master of 2025-07-16, the patches are written against it); to move
  to a newer upstream image, change the digest and check that the patches still apply.
- `cs_image/files/patches/`, applied with `patch -p1`, the build fails if a patch doesn't apply:
  - `manager-reload-vulns.patch` — the manager rereads services and vulns from the database every round (a new
    distribution of vulns works without a restart); a broken distribution skips only its service;
  - `old-scoring.patch` — the scoring before checksystem `fef8a83`: flag price = number of teams, flag points start
    from 1 and the victim keeps at least 1. Migration 2 of the database; an image without the patch doesn't start
    on such a database (migrate to 1 with the patched image first).

## During the game

SQL — on cs-db: `sudo -u postgres psql -d cs`.

- Pause a service (from the next round: status 111, not counted in SLA, flags of the service are not accepted):
  `update services set ts_start = now() + interval '1 hour' where name = 'X';`
  resume: `update services set ts_start = now() where name = 'X';`
- New version of a service X: dump first (`systemctl start cs-db-backup` on db-backup), pause, wait for a round with
  111 and an empty `checker` queue, then in one transaction
  `update flags set expired = true where service_id = (select id from services where name = 'X') and not expired;`
  `update services set path = 'checkers/X/vN/checker.py' where name = 'X';`
  (a new distribution of vulns: insert the rows into `vulns` and update `services.vulns` in the same transaction),
  rebuild the VMs of the service in the cloud, check the ports, resume.
- The manager doesn't need restarts. If needed: `docker restart cs_manager` on the master in the middle of a round.

## Backups (role cs_db_backup)

The replica follows the primary (slot `db_backup`, the primary keeps WAL up to `cs_pg_max_slot_wal_keep_size`), the
timer `cs-db-backup.timer` dumps it every 5 minutes into `/var/backups/cs/cs-YYYYmmdd-HHMM.dump` (UTC): the last 24 and
24 hourly ones are kept. Metrics for node exporter — dashboard CS in Grafana, block «Бэкап базы».

Restore (damaged data):
```
ansible-playbook cs-stop.yaml
sudo -u postgres dropdb cs && sudo -u postgres createdb -O cs cs        # on cs-db
sudo -u postgres pg_restore -d cs --exit-on-error cs-YYYYmmdd-HHMM.dump  # a dump copied from db-backup
ansible-playbook cs-start.yaml
```
cs-db is lost: make a fresh dump on db-backup (`systemctl start cs-db-backup`), put a new host into `[db]` and `[flags]`,
`cs.yaml`, restore the dump there, `cs-start.yaml`; then recreate the replica: on db-backup stop PostgreSQL, move
`/var/lib/postgresql/14/main` aside, `cs.yaml --limit db_backup`. There is no automatic failover. Never run `cs.yaml`
for a promoted db-backup while it is still in `[db_backup]`: the role would take a new base backup over it.

## Checkers

`../../checkers/<service>/...`, the path from `/app` is set in `cs_services`. Checkers run as subprocesses of the workers:
the stdout of a failed check is shown on the scoreboard to everyone (no flags or secrets there); one check (check, put,
get, get of an old flag) must fit into the round; heavy imports cost CPU on every run.
