# vuln_images — service VM images (Packer, Yandex Cloud)

`image.pkr.hcl` bakes `../services/<service>/<version>/` into `/home/<service>/` of a
Yandex Cloud image, with the docker images of the service (built and pulled at build time: the team VMs have no
public address and go out through a shared NAT); on boot `ctf-service@<service>` runs `docker compose up -d` there.
`router/router.pkr.hcl` is the image of the team router (built once).

## Build

From this directory (packer 1.7+), with the authorized key of a service account (`compute.editor`, `vpc.user` in
the folder) and `yandex.auto.pkrvars.hcl` filled in (folder, a subnet and a security group for the build VM). The group
(`ctf-builder-sg`) lets ssh in only from the CI runner: build there (`builder/`), or add your address to it first:

```
packer init image.pkr.hcl
packer build -var service_account_key_file=<key.json> -var service=example -var version=v1 .
```

The image is `<service>-<version>-<timestamp>` in the family `<service>` ("_" -> "-"). In
`../ansible/cloud/cloud_master/files/api_srv/vulnimages.json`, `<service>` is the image new
and restored team VMs get (switched at update time), `<service>_<version>` is for reference; keys use "_" for "-".

The router: `cd router && packer init . && packer build -var-file=../yandex.auto.pkrvars.hcl -var
service_account_key_file=<key.json> .`, its id goes to `ROUTER_IMAGE` in `ya_settings.py`.

The build fails if the service dir holds a checker, exploit, flag or cache
(`check_service_dir.sh`, see `../services/README.md`).

## CI

`.github/workflows/build-service-image.yml` builds on the runner via `builder/` (the key of the builder stays
there, `/etc/ctf-builder/ya_key.json`); a build from `master` records its id in `vulnimages.json`.
After changing this directory: `builder/deploy.sh root@<runner>`.

## Service layout

```
services/<service>/<version>/
  docker-compose.yml   # same published port in every version = tcp_port in ansible/cs/group_vars/cs.yml
  service/Dockerfile
  service/...
```

Sample: `../services/example/`, with `../checkers/example/` and `../sploits/example/`.
