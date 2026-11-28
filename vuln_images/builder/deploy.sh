#!/usr/bin/env bash
# Deploys the image builder from this repo to the CI runner host: copies the
# packer template, the guard and the wrapper there and runs install.sh as root.
# Re-run after changing any of them — the builder never takes them from CI.
#
#   vuln_images/builder/deploy.sh root@161.35.95.249
set -euo pipefail

target="${1:?usage: deploy.sh <ssh target, e.g. root@161.35.95.249>}"
here="$(cd "$(dirname "$0")/.." && pwd)"   # vuln_images/
stage=/root/ctf-builder-src                 # root-only staging copy on the host

tar -C "$here" -cf - image.pkr.hcl yandex.auto.pkrvars.hcl check_service_dir.sh check_docker_images.sh yandex_cloud_specific_setup.sh \
        router/router.pkr.hcl \
        service-boot/ctf-service@.service builder/build-image builder/install.sh \
    | ssh "$target" "install -d -m 0700 $stage && tar -C $stage --no-same-owner -xf - && bash $stage/builder/install.sh $stage"
