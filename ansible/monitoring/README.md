# Monitoring

Prometheus + Grafana on the host `mon` (10.10.10.3), Grafana at https://mon.cloud.ctfcup.io/ (nginx + Let's Encrypt).

## What is collected

| Job | Where | What |
|---|---|---|
| `node` | node exporter on mon, the VPN host and all hosts of the checksystem (`[vpn]`, `[cs]`) | CPU, memory, disks, network; on db-backup also the backup metrics (`cs_backup_*`, textfile collector) |
| `connectmon` | VPN host, `:9300` | connections between teams |
| `cs_nginx` | nginx exporter on mon → `http://10.10.10.10/basic_status` | requests and connections of the checksystem nginx |
| `cs_postgres` | postgres exporter on mon → cs-db, user `cs_monitoring` (read-only) | database + the game from `files/postgres-exporter-queries.yaml` (round, checks by status, queue, flags, score) + the replication slot of the backup |

Everything on mon listens only on 127.0.0.1 (no published ports). Node exporters on other hosts listen on the private
address; iptables reject 9100/9300 from the team networks (not persistent: rerun the play after a reboot of a host).
mon has no routes into the game network — keep it so.

## Access

Grafana: user `admin`, the password is generated on the first run into `credentials/grafana_admin_pass` (not in git).
Only the networks from `monitoring_allowed_networks` (`monitoring/defaults/main.yml`) get Grafana, others — 403.
Prometheus is not published: `ssh -L 9090:127.0.0.1:9090 root@<mon>`.

## Deployment

```
ansible-playbook monitoring.yaml                      # everything
ansible-playbook monitoring.yaml --limit monitoring   # only mon (prometheus config, exporters, grafana, dashboards)
ansible-playbook monitoring.yaml --limit vpn          # node exporter + iptables on the VPN host
ansible-playbook monitoring.yaml --limit cs           # node exporter + iptables on the checksystem hosts
```
The checksystem side (`basic_status` for mon, the database user `cs_monitoring`, the backup metrics) is configured by
`../cs/cs.yaml`, run it first. The password of `cs_monitoring` is shared: `../cs/credentials/pg_monitoring_pass`.

## Dashboards

`monitoring/files/dashboards/*.json` (provisioned, `allowUiUpdates`: changes in the UI are lost when the file changes):
- **VPN Dev** (`ctf-vpn`) — the VPN host: load, memory, traffic of the teams;
- **CS** (`ctf-cs`) — the game (round, statuses of the teams by services, queue and duration of checks, flags, score),
  nginx, PostgreSQL, backup of the database, hosts `cs-*` and db-backup.
