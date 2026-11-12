# Vuln image (service VM) — Packer

Builds the DigitalOcean snapshot that a team's service VM runs. One snapshot per
service **version**: the sources in the repo's top-level `services/<service>/<version>/`
(a sibling of this `vuln_images/`, next to `checkers/` and `sploits/`, as in
hitbsecconf-ctf-2023) are baked into `/home/<service>/`, built with `docker-compose
build`, and started on boot by `ctf-service@<service>`. The template resolves
`services/` next to itself (`path.root/../services`), so run packer from this directory.

## Build

1. Install packer 1.7.0+ : https://developer.hashicorp.com/packer/install
2. `packer init image.pkr.hcl`
3. DO API token: https://cloud.digitalocean.com/account/api/tokens
4. (optional, fast fail) scan the service dir before spending a droplet:
   `./check_service_dir.sh ../services/example/v1`
5. Build a version (defaults are `service=example`, `version=v1`):

   ```
   packer build -var "api_token=<TOKEN>" -var "service=example" -var "version=v1" .
   ```

   The snapshot is named `<service>-<version>-<timestamp>` (e.g. `example-v1-...`).
   Record its id and put the **v1** snapshot id into
   `../ansible/cloud/cloud_master/files/api_srv/do_vulnimages.json` (`{"<service>": <id>}`); that is
   the image new / rebuilt VMs of the service get. Other versions are used at update
   time (cloud rebuild + checker switch, see `doc/updates.md`).

   For a single-version service, keep the sources in `services/<service>/` and pass
   `-var "version="` (empty): the snapshot is named just `<service>-<timestamp>`.

   The build runs `check_service_dir.sh` on the service dir (on the controller before
   the upload) and again on the VM after the copy: if the dir holds a checker, an
   exploit, a flag, a writeup or a local cache (`__pycache__`, `*.db`, `.git`, ...),
   the build fails and no snapshot is made. See `../services/README.md`.

## Layout of a service

Top-level in the repo (sources live with the other per-service artifacts):

```
services/<service>/<version>/   docker-compose.yml, service/Dockerfile, service/...
checkers/<service>/<version>/   checker.py (+ requirements.txt)
sploits/<service>/<version>/    exploit.py
```

`services/<service>/<version>/`:
```
  docker-compose.yml        # one or more containers; same published port in every version
  service/Dockerfile        # the service image
  service/...               # the service code
```

`service-boot/ctf-service@.service` runs `docker-compose up -d` in `/home/<service>` on
boot. The published port must match the service's `tcp_port` in the checksystem
(`ansible/cs/group_vars/cs.yml`): the watcher checks it, the checkers connect to it.

## example — the template service

`services/example/v1..v4/` is a minimal notes service (Python standard library only,
`ThreadingHTTPServer` + sqlite3, port **8080**) meant as a sample for service authors.
Each version closes the previous bug and adds a feature:

| version | fixes | new feature | planted vuln |
|---|---|---|---|
| v1 | — | notes + auth | IDOR: `GET /api/notes/<id>` has no owner check |
| v2 | IDOR | search | SQL injection in `GET /api/search?q=` |
| v3 | SQLi | share link | predictable share token `md5(note_id)` |
| v4 | token | file export | path traversal in `GET /api/files/<name>` |

Checkers: `../../../checkers/example/v1..v4/checker.py`. Exploits + a submit runner:
`../../../sploits/example/`. The flag is a note body; `/flag_ids` exposes
`{"user","note_id"}`. Rules for versioned services and the in-game update procedure are
in `doc/updates.md`.
