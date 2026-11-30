packer {
  required_plugins {
    yandex = {
      version = ">= 1.1.3"
      source  = "github.com/hashicorp/yandex"
    }
  }
}

# On the CI runner it is the builder's own key file (vuln_images/builder/), never anything from the CI job:
# the authorized key of the builder's service account (compute.editor, vpc.user in the folder).
variable "service_account_key_file" {
  type      = string
  sensitive = true
}

# Where the build VM runs and the image is kept: yandex.auto.pkrvars.hcl next to this file (not secret).
variable "folder_id" {
  type = string
}

# a subnet of the folder for the build VM (it gets a public address for the build: apt, docker pulls)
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

# Which service and which version to bake into the image. The service sources
# live in the top-level services/<service>/<version>/ (next to checkers/ and
# sploits/) and are deployed to /home/<service>/. Every service is versioned.
variable "service" {
  type    = string
  default = "example"
}

variable "version" {
  type    = string
  default = "v1"

  validation {
    condition     = can(regex("^v[0-9]+$", var.version))
    error_message = "The version must be vN (v1, v2, ...): every service is versioned."
  }
}

locals {
  # services/ sits next to this top-level vuln_images/ directory
  src_dir = "${path.root}/../services/${var.service}/${var.version}/"
  tag     = "${var.service}-${var.version}"
  # Yandex Cloud names: [a-z0-9-]
  family = replace(lower(var.service), "_", "-")
}

source "yandex" "vuln_image" {
  service_account_key_file = var.service_account_key_file
  folder_id                = var.folder_id
  zone                     = var.zone
  subnet_id                = var.subnet_id
  use_ipv4_nat             = true
  security_group_ids       = [var.security_group_id]

  source_image_family = "ubuntu-2204-lts"
  image_name          = "${local.family}-${var.version}-{{timestamp}}"
  image_family        = local.family
  image_description   = local.tag
  platform_id         = "standard-v3"
  instance_cores      = 2
  instance_mem_gb     = 4
  disk_type           = "network-ssd"
  disk_size_gb        = 20

  # build as root, as on the team VMs (the image of Ubuntu disables root by default)
  ssh_username = "root"
  metadata = {
    user-data = "#cloud-config\ndisable_root: false\n"
  }
}

build {
  sources = ["source.yandex.vuln_image"]

  # GUARD (controller-side): never bake checker/exploit/flag material into the
  # image. Runs first, so a dirty service dir fails the build before the long
  # apt/docker steps. The same script is re-run on the VM after the copy below.
  provisioner "shell-local" {
    inline = ["bash '${path.root}/check_service_dir.sh' '${local.src_dir}'"]
  }

  provisioner "shell" {
    inline_shebang = "/bin/sh -ex"
    environment_vars = [
      "DEBIAN_FRONTEND=noninteractive",
    ]
    inline = [
      # cloud-init of the build VM runs its own apt: wait for it, otherwise the apt lists may be half written
      "cloud-init status --wait > /dev/null || true",
      "while ps -opid= -C apt-get > /dev/null; do sleep 1; done",
      "apt-get clean",
      # apt-get update sometime may fail
      "for i in `seq 1 3`; do apt-get update && break; sleep 10; done",

      "apt-get dist-upgrade -y -o Dpkg::Options::='--force-confdef' -o Dpkg::Options::='--force-confold'",

      # Install docker and docker compose v2 (the plugin: `docker compose`). Not the v1 binary — v1 hangs on an
      # interactive prompt when a rebuilt image replaces a running one (KeyError ContainerConfig), so a team's
      # `docker-compose up -d --build` to patch would hang; v2 recreates cleanly.
      # No nfs-common: its rpcbind (port 111) was reachable by the other teams over the game network.
      "apt-get install -y -q apt-transport-https ca-certificates curl gnupg",
      "curl -fsSL https://download.docker.com/linux/ubuntu/gpg | gpg --dearmor -o /usr/share/keyrings/docker.gpg",
      "echo \"deb [arch=amd64 signed-by=/usr/share/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu $(lsb_release -cs) stable\" > /etc/apt/sources.list.d/docker.list",
      "for i in `seq 1 3`; do apt-get update && break; sleep 10; done",
      "apt-get install -y -q docker-ce docker-compose-plugin",
      # shim so `docker-compose` (teams type it out of habit) also runs v2
      "printf '#!/bin/sh\\nexec docker compose \"$@\"\\n' > /usr/local/bin/docker-compose",
      "chmod +x /usr/local/bin/docker-compose",

      # Install haveged, otherwise docker compose may hang: https://stackoverflow.com/a/68172225/1494610
      "apt-get install -y -q haveged",

      # Add the user for the service
      "useradd -m -s /bin/bash ${var.service}",
    ]
  }

  ## Onboot docker-compose run service
  provisioner "file" {
    source      = "service-boot/ctf-service@.service"
    destination = "/etc/systemd/system/ctf-service@.service"
  }

  # Copy the chosen service+version into the service user's home
  provisioner "file" {
    source      = "${local.src_dir}"
    destination = "/home/${var.service}/"
  }

  # GUARD (on the VM): re-scan what actually landed in the home before building,
  # defense in depth against anything the copy or build could pull in.
  provisioner "file" {
    source      = "check_service_dir.sh"
    destination = "/root/check_service_dir.sh"
  }
  provisioner "shell" {
    inline = [
      "bash /root/check_service_dir.sh /home/${var.service}",
      "rm -f /root/check_service_dir.sh",
    ]
  }

  # Build the service, bake every image it uses into the VM image (the team VMs have no public address and go to
  # the internet through a shared NAT: pulling from Docker Hub on every boot would hit its limits), enable it
  provisioner "shell" {
    inline = [
      "cd ~${var.service}",
      "docker compose build",
      "docker compose pull --ignore-buildable",

      "systemctl daemon-reload",
      "systemctl enable ctf-service@${var.service}",
    ]
  }

  # GUARD (docker): nothing but what the service runs on — no build cache (intermediate layers), only the images
  # of the compose file and the FROM images of its Dockerfiles; anything else fails the build (check_docker_images.sh)
  provisioner "file" {
    source      = "check_docker_images.sh"
    destination = "/root/check_docker_images.sh"
  }
  provisioner "shell" {
    inline = [
      "bash /root/check_docker_images.sh /home/${var.service}",
      "rm -f /root/check_docker_images.sh",
    ]
  }

  # ssh with the team's password, a clean first boot of every team VM
  provisioner "shell" {
    script = "yandex_cloud_specific_setup.sh"
  }

  # Record the image id (artifact_id) so a build — in CI or by hand — can read it from manifest.json instead of
  # scraping packer output.
  post-processor "manifest" {
    output     = "manifest.json"
    strip_path = true
    custom_data = {
      service = "${local.tag}"
    }
  }
}
