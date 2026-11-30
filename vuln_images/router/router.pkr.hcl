packer {
  required_plugins {
    yandex = {
      version = ">= 1.1.3"
      source  = "github.com/hashicorp/yandex"
    }
  }
}

# The image of the team router in Yandex Cloud (ansible/cloud/README.md, "Router and Service Images").
# Built once, with the same key and folder as the service images (on the CI runner, as root, packer as the builder
# user), from a copy in the builder's work dir as build-image does: packer writes manifest.json into the current dir,
# /opt/ctf-builder is root-owned
#   w=$(sudo -u builder mktemp -d /var/lib/ctf-builder/work/router.XXXXXX)
#   sudo -u builder cp -r /opt/ctf-builder $w/vuln_images
#   cd $w/vuln_images/router && sudo -u builder -H packer build \
#     -var-file=../yandex.auto.pkrvars.hcl -var service_account_key_file=/etc/ctf-builder/ya_key.json .
#   cat manifest.json; cd /; rm -r $w
# Then its id (artifact_id) goes to ROUTER_IMAGE in ansible/cloud/cloud_master/files/api_srv/ya_settings.py.
# The router gets two interfaces from the cloud: eth0 with the public address, eth1 = 10.6X.Y.3 in the subnet of the
# VMs (its netplan comes with the user-data of create_team_instance.py). Teams have root on it: nothing secret here.

variable "service_account_key_file" {
  type      = string
  sensitive = true
}

variable "folder_id" {
  type = string
}

variable "subnet_id" {
  type = string
}

# the security group of the build VM, in the network of subnet_id: ssh only from the CI runner (packer), all out
# (the default group of a network lets in everything)
variable "security_group_id" {
  type = string
}

variable "zone" {
  type    = string
  default = "ru-central1-a"
}

source "yandex" "router" {
  service_account_key_file = var.service_account_key_file
  folder_id                = var.folder_id
  zone                     = var.zone
  subnet_id                = var.subnet_id
  use_ipv4_nat             = true
  security_group_ids       = [var.security_group_id]

  source_image_family = "ubuntu-2204-lts"
  image_name          = "ctf-router-{{timestamp}}"
  image_family        = "ctf-router"
  image_description   = "team router of the ctf cloud"
  platform_id         = "standard-v3"
  instance_cores      = 2
  instance_mem_gb     = 2
  disk_type           = "network-ssd"
  disk_size_gb        = 10

  ssh_username = "root"
  metadata = {
    user-data = "#cloud-config\ndisable_root: false\n"
  }
}

build {
  sources = ["source.yandex.router"]

  provisioner "shell" {
    inline_shebang = "/bin/sh -ex"
    environment_vars = [
      "DEBIAN_FRONTEND=noninteractive",
    ]
    inline = [
      "cloud-init status --wait > /dev/null || true",
      "while ps -opid= -C apt-get > /dev/null; do sleep 1; done",
      "for i in `seq 1 3`; do apt-get update && break; sleep 10; done",
      "apt-get dist-upgrade -y -o Dpkg::Options::='--force-confdef' -o Dpkg::Options::='--force-confold'",
      # iptables-persistent asks whether to save the rules: answer beforehand
      "echo iptables-persistent iptables-persistent/autosave_v4 boolean true | debconf-set-selections",
      "echo iptables-persistent iptables-persistent/autosave_v6 boolean true | debconf-set-selections",
      "apt-get install -y -q openvpn iptables-persistent net-tools",

      "iptables -t nat -A POSTROUTING -o eth0 -j MASQUERADE",
      "iptables-save > /etc/iptables/rules.v4",

      "printf 'net.ipv4.ip_forward = 1\\nnet.nf_conntrack_max = 524288\\nnet.netfilter.nf_conntrack_max = 524288\\n' > /etc/sysctl.d/60-ctf-router.conf",
    ]
  }

  # ssh with the team's password, a clean first boot of every router
  provisioner "shell" {
    script = "${path.root}/../yandex_cloud_specific_setup.sh"
  }

  post-processor "manifest" {
    output     = "manifest.json"
    strip_path = true
  }
}
