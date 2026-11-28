#!/usr/bin/env bash
# GUARD (docker, on the build VM): the VM image keeps only what the service runs on and is rebuilt from.
#
#   check_docker_images.sh <service dir>
#
# 1. The build cache is removed: it keeps the intermediate layers (a build stage from sources, anything a Dockerfile
#    fetched while building) that the service does not need to run. Dangling images too.
# 2. The base images of the Dockerfiles (FROM) are pulled: BuildKit keeps them only in the build cache removed above,
#    and the teams rebuild the service after patching (the VMs have no public address: pulling from Docker Hub
#    through the shared NAT of the cloud would hit its limits).
# 3. The images left must be the images of the compose file plus these base images, compared by image id (an image
#    pinned by a digest has no tag). Any other image fails the build, so does a missing one. The list goes to the log.
set -euo pipefail

dir="${1:?usage: check_docker_images.sh <service dir>}"
cd "$dir"

docker builder prune -af > /dev/null
docker image prune -f > /dev/null

# a reference as docker resolves it: name@sha256:... if pinned (the tag is ignored then), else name:tag (:latest if none)
canon() {
    local ref=$1 name
    if [[ $ref == *@sha256:* ]]; then
        name=${ref%%@*}
        [[ ${name##*/} == *:* ]] && name=${name%:*}
        echo "$name@${ref#*@}"
    elif [[ ${ref##*/} == *:* ]]; then
        echo "$ref"
    else
        echo "$ref:latest"
    fi
}

# FROM may have --platform=..., AS <stage>; a stage name or scratch is not an image
stages=$(find . -iname 'Dockerfile*' -type f -exec awk 'toupper($1) == "FROM" {for (i = 2; i <= NF; i++) if (toupper($i) == "AS") print $(i + 1)}' {} + | sort -u)
froms=$(find . -iname 'Dockerfile*' -type f -exec awk 'toupper($1) == "FROM" {for (i = 2; i <= NF; i++) if ($i !~ /^--/) {print $i; break}}' {} + \
        | grep -vxF -f <(printf '%s\n' scratch $stages) | while read -r ref; do canon "$ref"; done | sort -u || true)
composed=$(docker compose config --images | grep -v '^$' | while read -r ref; do canon "$ref"; done | sort -u)

# the base images that compose does not build itself
for ref in $(comm -23 <(echo "$froms" | grep -v '^$') <(echo "$composed")); do
    if ! docker pull -q "$ref" > /dev/null; then
        echo "GUARD: cannot pull the base image $ref (FROM of a Dockerfile)" >&2
        exit 1
    fi
done

want_ids=""
missing=""
for ref in $(printf '%s\n%s\n' "$composed" "$froms" | grep -v '^$' | sort -u); do
    if id=$(docker image inspect --format '{{.Id}}' "$ref" 2> /dev/null); then
        want_ids+="$id"$'\n'
    else
        missing+="  $ref"$'\n'
    fi
done
have_ids=$(docker images -q --no-trunc | sort -u)
extra_ids=$(comm -13 <(echo "$want_ids" | grep -v '^$' | sort -u) <(echo "$have_ids"))

describe() { docker image inspect --format '{{.Id}} {{join .RepoTags " "}} {{join .RepoDigests " "}}' "$@" | sed 's/^/  /'; }
echo "baked docker images:"
[ -n "$have_ids" ] && describe $have_ids

if [ -n "$extra_ids" ]; then
    echo "GUARD: docker images the service does not use (not in the compose file nor a FROM of its Dockerfiles):" >&2
    describe $extra_ids >&2
    exit 1
fi
if [ -n "$missing" ]; then
    echo "GUARD: images of the service not baked (they would be pulled on every boot):" >&2
    printf '%s' "$missing" >&2
    exit 1
fi
echo "check_docker_images: ok, $(echo "$have_ids" | grep -c .) images, no build cache"
