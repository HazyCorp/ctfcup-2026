# vuln_images — service VM images (Packer)

`image.pkr.hcl` bakes `../services/<service>/<version>/` into `/home/<service>/` of a
DigitalOcean snapshot; on boot `ctf-service@<service>` runs `docker-compose up -d` there.

## Build

From this directory (packer 1.7+):

```
packer init image.pkr.hcl
packer build -var "api_token=<DO token>" -var "service=example" -var "version=v1" .
```

The snapshot is `<service>-<version>-<timestamp>`. Put the **v1** id into
`../ansible/cloud/cloud_master/files/api_srv/do_vulnimages.json` (`{"<service>": <id>}`);
other versions are for in-game updates. A single-version service lives in
`services/<service>/` and is built with `-var "version="`.

The build fails if the service dir holds a checker, exploit, flag or cache
(`check_service_dir.sh`, see `../services/README.md`).

## CI

`.github/workflows/build-service-image.yml` builds on the runner via `builder/` (the DO token stays there).
After changing this directory: `builder/deploy.sh root@161.35.95.249`.

## Service layout

```
services/<service>/<version>/
  docker-compose.yml   # same published port in every version = tcp_port in ansible/cs/group_vars/cs.yml
  service/Dockerfile
  service/...
```

Sample: `../services/example/`, with `../checkers/example/` and `../sploits/example/`.
