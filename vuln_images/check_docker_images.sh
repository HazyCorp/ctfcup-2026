#!/usr/bin/env bash
# GUARD (docker, on the build VM): the VM image keeps only what the service runs on.
#
#   check_docker_images.sh <service dir>
#
# 1. The build cache is removed: it keeps the intermediate layers (a build stage from sources, anything a Dockerfile
#    fetched while building) that the service does not need to run. Dangling images too.
# 2. The images left must be the images of the compose file plus the FROM images of the Dockerfiles of the service
#    (kept: the teams rebuild the service after patching, the VMs have no public address). Any other image fails
#    the build. The list goes to the build log.
set -euo pipefail

dir="${1:?usage: check_docker_images.sh <service dir>}"
cd "$dir"

docker builder prune -af > /dev/null
docker image prune -f > /dev/null

# compose may write an image without a tag (= :latest); FROM may have --platform=..., AS <stage>, @sha256:...
norm() { sed -E 's/@sha256:[0-9a-f]+$//; /:[^/]*$/!s/$/:latest/'; }
stages=$(find . -iname 'Dockerfile*' -type f -exec awk 'toupper($1) == "FROM" {for (i = 2; i <= NF; i++) if (toupper($i) == "AS") print $(i + 1)}' {} + | sort -u)
froms=$(find . -iname 'Dockerfile*' -type f -exec awk 'toupper($1) == "FROM" {for (i = 2; i <= NF; i++) if ($i !~ /^--/) {print $i; break}}' {} + \
        | grep -vxF -f <(printf '%s\n' scratch $stages) || true)
want=$( { docker compose config --images; echo "$froms"; } | grep -v '^$' | norm | sort -u)
have=$(docker images --format '{{.Repository}}:{{.Tag}}' | grep -vxF '<none>:<none>' | sort -u)

echo "baked docker images:"
echo "$have" | sed 's/^/  /'

extra=$(comm -13 <(echo "$want") <(echo "$have"))
if [ -n "$extra" ]; then
    echo "GUARD: docker images the service does not use (not in the compose file nor a FROM of its Dockerfiles):" >&2
    echo "$extra" | sed 's/^/  /' >&2
    exit 1
fi
missing=$(comm -23 <(echo "$want") <(echo "$have"))
if [ -n "$missing" ]; then
    echo "GUARD: images of the service not baked (they would be pulled on every boot):" >&2
    echo "$missing" | sed 's/^/  /' >&2
    exit 1
fi
echo "check_docker_images: ok, $(echo "$have" | grep -c .) images, no build cache"
