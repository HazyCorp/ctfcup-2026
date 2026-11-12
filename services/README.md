# services/

Source of the vulnerable services, one directory per service, one subdirectory
per version (as in hitbsecconf-ctf-2023). A service VM image is built from one
`services/<service>/<version>/` by `../vuln_images/image.pkr.hcl`.

```
services/<service>/<version>/
  docker-compose.yml        # one or more containers; same published port in every version
  service/Dockerfile
  service/...               # the service code
```

**This directory ships to the teams.** The image copies the whole
`services/<service>/<version>/` into `/home/<service>/` on the team VM — on
purpose, because teams run and patch the service. So a service dir must contain
**only the service**:

- **no checkers** — they live in `../checkers/<service>/<version>/`;
- **no exploits / sploits** — `../sploits/<service>/<version>/`;
- **no flags** (real or test), **no writeups / solutions**;
- **no local state or caches** — `__pycache__`, `*.pyc`, `*.db`/`*.sqlite`, `.git`.

This is enforced: `../vuln_images/check_service_dir.sh <dir>` rejects any of the
above, and `image.pkr.hcl` runs it twice (on the controller before the upload and
on the VM after the copy), so a dirty service dir fails the build instead of
leaking. Run it yourself before a build for a fast fail:

```
../vuln_images/check_service_dir.sh example/v1
```

The guard is a safety net, not a licence to be sloppy — keep checkers, exploits
and flags out of `services/` to begin with.
