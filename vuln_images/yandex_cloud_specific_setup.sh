#!/bin/bash
# The last step of an image (service VM or router) for Yandex Cloud: root logs in with the team's password (the
# user-data of the cloud sets it), and every team VM boots as a fresh instance.

set -ex

# sshd takes the first value it reads: 00-ctf.conf comes before 50-cloud-init.conf of the image
cat > /etc/ssh/sshd_config.d/00-ctf.conf <<'EOF'
PermitRootLogin yes
PasswordAuthentication yes
EOF

# cloud-init must not turn the password login off or lock root again on the first boot of a team VM
cat > /etc/cloud/cloud.cfg.d/99-ctf.cfg <<'EOF'
ssh_pwauth: true
disable_root: false
EOF

# nothing of the build in the image: the key packer logged in with, cloud-init state (a team VM runs its own
# user-data), machine-id (DHCP and journald ids must differ between VMs), the history
truncate -s 0 /root/.ssh/authorized_keys
rm -f /root/.bash_history
cloud-init clean --logs
journalctl --rotate > /dev/null 2>&1 || true
journalctl --vacuum-time=1s > /dev/null 2>&1 || true
truncate -s 0 /etc/machine-id
