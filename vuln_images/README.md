# vuln_images — service VM images (Packer)

`image.pkr.hcl` bakes `../services/<service>/<version>/` into `/home/<service>/` of a
DigitalOcean snapshot; on boot `ctf-service@<service>` runs `docker-compose up -d` there.

## Build

From this directory (packer 1.7+):

```
packer init image.pkr.hcl
packer build -var "api_token=<DO token>" -var "service=example" -var "version=v1" .
```

The snapshot is `<service>-<version>-<timestamp>`. In
`../ansible/cloud/cloud_master/files/api_srv/do_vulnimages.json`, `<service>` is the image new
and restored team VMs get (switched at update time), `<service>_<version>` is for reference.

The build fails if the service dir holds a checker, exploit, flag or cache
(`check_service_dir.sh`, see `../services/README.md`).

## CI

`.github/workflows/build-service-image.yml` builds on the runner via `builder/` (the DO token stays there);
a build from `master` records its id in `do_vulnimages.json`.
After changing this directory: `builder/deploy.sh root@161.35.95.249`.

## Service layout

```
services/<service>/<version>/
  docker-compose.yml   # same published port in every version = tcp_port in ansible/cs/group_vars/cs.yml
  service/Dockerfile
  service/...
```

Sample: `../services/example/`, with `../checkers/example/` and `../sploits/example/`.
