#!/usr/bin/env bash
# Sets up the image builder on the CI runner host. Run as root; idempotent, so
# re-run it (via deploy.sh) after changing the packer template or the wrapper.
#
#   bash install.sh <vuln_images dir>
#
# Result:
#   builder                    system user that runs packer (no login)
#   /etc/ctf-builder/ya_key.json  key of the builder's Yandex Cloud service account, root:builder 0640 —
#                                 put it there yourself (yc iam key create --service-account-name ... --output)
#   /opt/ctf-builder/          packer templates (service image, router/) + guard, root-owned (never taken from CI)
#   /usr/local/sbin/build-image  the wrapper
#   /etc/sudoers.d/ctf-builder   the runner user may run only the wrapper, as builder
set -euo pipefail

SRC="${1:?usage: install.sh <vuln_images dir>}"
RUNNER_USER=gha
BUILDER=builder
BUILDER_HOME=/var/lib/ctf-builder
TOKEN_DIR=/etc/ctf-builder
TEMPLATE_DIR=/opt/ctf-builder

[ "$(id -u)" -eq 0 ] || { echo "install.sh: run as root" >&2; exit 1; }
for f in image.pkr.hcl yandex.auto.pkrvars.hcl check_service_dir.sh check_docker_images.sh yandex_cloud_specific_setup.sh \
         router/router.pkr.hcl \
         service-boot/ctf-service@.service builder/build-image; do
    [ -f "$SRC/$f" ] || { echo "install.sh: missing $SRC/$f" >&2; exit 1; }
done
id "$RUNNER_USER" >/dev/null || { echo "install.sh: no runner user $RUNNER_USER" >&2; exit 1; }

echo "== user $BUILDER =="
id "$BUILDER" >/dev/null 2>&1 \
    || useradd --system --home-dir "$BUILDER_HOME" --create-home --shell /usr/sbin/nologin "$BUILDER"
install -d -m 0700 -o "$BUILDER" -g "$BUILDER" "$BUILDER_HOME" "$BUILDER_HOME/work"

echo "== token dir $TOKEN_DIR =="
install -d -m 0750 -o root -g "$BUILDER" "$TOKEN_DIR"
if [ -f "$TOKEN_DIR/ya_key.json" ]; then
    chown root:"$BUILDER" "$TOKEN_DIR/ya_key.json"
    chmod 0640 "$TOKEN_DIR/ya_key.json"
fi

echo "== template $TEMPLATE_DIR =="
install -d -m 0755 -o root -g root "$TEMPLATE_DIR" "$TEMPLATE_DIR/service-boot" "$TEMPLATE_DIR/router"
install -m 0644 -o root -g root "$SRC/image.pkr.hcl" "$SRC/yandex.auto.pkrvars.hcl" "$TEMPLATE_DIR/"
install -m 0644 -o root -g root "$SRC/router/router.pkr.hcl" "$TEMPLATE_DIR/router/"
install -m 0755 -o root -g root "$SRC/check_service_dir.sh" "$SRC/check_docker_images.sh" "$SRC/yandex_cloud_specific_setup.sh" "$TEMPLATE_DIR/"
rm -f "$TEMPLATE_DIR/digital_ocean_specific_setup.sh"   # of the DigitalOcean template
install -m 0644 -o root -g root "$SRC/service-boot/ctf-service@.service" "$TEMPLATE_DIR/service-boot/"

echo "== wrapper /usr/local/sbin/build-image =="
install -m 0755 -o root -g root "$SRC/builder/build-image" /usr/local/sbin/build-image

echo "== sudo rule =="
# a name with a dot is ignored by sudo, so the rule appears only after visudo accepts it
tmp="$(mktemp /etc/sudoers.d/.ctf-builder.XXXXXX)"
printf '%s ALL=(%s) NOPASSWD: /usr/local/sbin/build-image\n' "$RUNNER_USER" "$BUILDER" > "$tmp"
chmod 0440 "$tmp"
visudo -cqf "$tmp"
mv "$tmp" /etc/sudoers.d/ctf-builder

echo "== packer plugins for $BUILDER =="
sudo -u "$BUILDER" -H env CHECKPOINT_DISABLE=1 bash -c "cd '$TEMPLATE_DIR' && packer init image.pkr.hcl"

echo
if [ -s "$TOKEN_DIR/ya_key.json" ]; then
    echo "install.sh: done, key present"
else
    echo "install.sh: done; NO KEY YET — put it into $TOKEN_DIR/ya_key.json (root:$BUILDER 0640)"
fi
