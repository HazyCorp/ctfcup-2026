#!/usr/bin/env bash
# Sets up the image builder on the CI runner host. Run as root; idempotent, so
# re-run it (via deploy.sh) after changing the packer template or the wrapper.
#
#   bash install.sh <vuln_images dir>
#
# Result:
#   builder                    system user that runs packer (no login)
#   /etc/ctf-builder/do_token  DigitalOcean token, root:builder 0640 — put it there yourself
#   /opt/ctf-builder/          packer template + guard, root-owned (never taken from CI)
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
for f in image.pkr.hcl check_service_dir.sh digital_ocean_specific_setup.sh \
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
if [ -f "$TOKEN_DIR/do_token" ]; then
    chown root:"$BUILDER" "$TOKEN_DIR/do_token"
    chmod 0640 "$TOKEN_DIR/do_token"
fi

echo "== template $TEMPLATE_DIR =="
install -d -m 0755 -o root -g root "$TEMPLATE_DIR" "$TEMPLATE_DIR/service-boot"
install -m 0644 -o root -g root "$SRC/image.pkr.hcl" "$TEMPLATE_DIR/"
install -m 0755 -o root -g root "$SRC/check_service_dir.sh" "$SRC/digital_ocean_specific_setup.sh" "$TEMPLATE_DIR/"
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
if [ -s "$TOKEN_DIR/do_token" ]; then
    echo "install.sh: done, token present"
else
    echo "install.sh: done; NO TOKEN YET — put it into $TOKEN_DIR/do_token (root:$BUILDER 0640)"
fi
