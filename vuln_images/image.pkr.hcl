packer {
  required_plugins {
    digitalocean = {
      version = ">= 1.0.0"
      source  = "github.com/hashicorp/digitalocean"
    }
  }
}

# On the CI runner it comes from the builder's own token file as PKR_VAR_api_token
# (vuln_images/builder/), never from the CI job. sensitive: masked in packer output.
variable "api_token" {
  type      = string
  sensitive = true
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
}

source "digitalocean" "vuln_image" {
  droplet_name  = "${local.tag}-{{timestamp}}"
  snapshot_name = "${local.tag}-{{timestamp}}"
  api_token     = var.api_token
  image         = "ubuntu-22-04-x64"
  region        = "ams3"
  size          = "s-2vcpu-4gb"
  ssh_username  = "root"
}

build {
  sources = ["source.digitalocean.vuln_image"]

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
      # Wait apt-get lock
      "while ps -opid= -C apt-get > /dev/null; do sleep 1; done",
      "apt-get clean",
      # apt-get update sometime may fail
      "for i in `seq 1 3`; do apt-get update && break; sleep 10; done",

      # Wait apt-get lock
      "while ps -opid= -C apt-get > /dev/null; do sleep 1; done",

      "apt-get dist-upgrade -y -o Dpkg::Options::='--force-confdef' -o Dpkg::Options::='--force-confold'",
      "for i in `seq 1 3`; do apt-get update && break; sleep 10; done",
      "apt-get upgrade -y -q -o Dpkg::Options::='--force-confdef' -o Dpkg::Options::='--force-confold'",

      # Install docker and docker compose v2 (the plugin: `docker compose`). Not the v1 binary — v1 hangs on an
      # interactive prompt when a rebuilt image replaces a running one (KeyError ContainerConfig), so a team's
      # `docker-compose up -d --build` to patch would hang; v2 recreates cleanly.
      "apt-get install -y -q apt-transport-https ca-certificates nfs-common",
      "curl -fsSL https://download.docker.com/linux/ubuntu/gpg | sudo apt-key add -",
      "add-apt-repository \"deb [arch=amd64] https://download.docker.com/linux/ubuntu $(lsb_release -cs) stable\"",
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

  # Build and run the service for the first time
  provisioner "shell" {
    inline = [
      "cd ~${var.service}",
      "docker compose build",

      "systemctl daemon-reload",
      "systemctl enable ctf-service@${var.service}",
    ]
  }

  # Fix some internal digitalocean+cloud-init scripts to be compatible with our cloud infrastructure
  provisioner "shell" {
    script = "digital_ocean_specific_setup.sh"
  }

  # Record the snapshot id (artifact_id = "<region>:<id>") so a build — in CI or
  # by hand — can read it from manifest.json instead of scraping packer output.
  post-processor "manifest" {
    output     = "manifest.json"
    strip_path = true
    custom_data = {
      service = "${local.tag}"
    }
  }
}
