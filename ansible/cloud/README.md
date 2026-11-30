The Cloud-server provides participants the console where they can do various actions with their vulnerable images: create, reboot, checkpoint and so on. The images are run in Yandex Cloud (the DNS zone stays in DigitalOcean). In addition to vulnerable images, for every team the special vm called team router is set up. This router contains the OpenVPN server allowing participants to enter the game network. Also the trafic between vulnerable images and game network flows through this router. Participants have root access to their router (SSH on port 22, the password is shown by get_router_info in the cloud console) and can connect or disconnect it from the game network using the cloud console.

Participants authenticate in the console by tokens, so they should be sent to them somehow, for example, using email or telegram bots.

### Network of a team in Yandex Cloud ###

Yandex Cloud takes the first two addresses of every subnet (.1 gateway, .2 DNS), so for team N (10.6X.Y. = 10.(60 + N / 256).(N % 256).):

- the network `teamN`, the subnet `teamN-vms` 10.6X.Y.0/25: the router 10.6X.Y.3 (its second interface) and the service VMs 10.6X.Y.<vm>, vm >= 4 (the numbers of services.txt), **without public addresses**; its route table: 0.0.0.0/0 -> the NAT gateway (one for the folder), 10.60.0.0/14, 10.80.0.0/14, 10.10.10.0/24 -> the router;
- the subnet `teamN-ext` 172.(16 + N / 256).(N % 256).0/28 with the first interface of the router and its public address (no default route there: a public address does not work behind one);
- two security groups per team: `teamN-sg` on both interfaces of the router and on the open VMs (in: 10.0.0.0/8 — the game through the router and the network of the team; UDP 30000-40000, TCP 22, ICMP from anywhere — the players and ssh to the router), and the default group of the network (Yandex Cloud creates it with the network, it can not be deleted) with its rules replaced by "nothing in" — on the closed VMs. One group is enough for the router and the VMs: the VMs have no public address, from the internet they are reachable only through the router, and the router is the team's. A VM is created closed, make_vm_available.py / make_vm_unavailable.py replace its group in one operation. The scripts close the default group again if it lets something in, check_cloud_state.py reports it and every interface without a group (it would get the default group of its network: in the jury network it lets in everything).
- A boot disk can not be replaced in Yandex Cloud: restoring a VM (init or a snapshot of the team) deletes it and creates it again with the same name, internal address, group and user-data.

### Pre-requirements ###

To deploy Cloud server you should set up the VPN server first (see ../vpn). The client VPN configs should already be generated for connecting team routers to main VPN server.

The Cloud server can be deployed to some Ubuntu 22.04 box. The server should have at least 8GB RAM and 4 CPU cores. For big competitions server with 32GB RAM and 8 CPU cores is recommended. The server must have SSH up configured to accept the root user by key and network connectivity to the Yandex Cloud and DigitalOcean APIs.

The cloud and folder in Yandex Cloud should be created and paid, the quotas raised (the defaults are tiny: 12 VMs, 2 networks, 8 public addresses...): for N teams and S services at least (N * (S + 1) + 10) VMs, N + 2 networks, 2 * N + 2 subnets, N + 2 route tables, 2 * N + 10 security groups (with the default group of every network), N + 10 public addresses, snapshots for the teams (MAX_TEAM_SNAPSHOTS per VM), and the cores/memory/SSD of all of them. Yandex Cloud runs at most 15 operations at a time per folder; the scripts retry.

All VMs and other objects are created in the zone ZONE of cloud\_master/files/api\_srv/ya\_settings.py (ru-central1-a), the same zone is in ../../vuln_images/yandex.auto.pkrvars.hcl.

### Prepare ###

The DNS zone, like cloud.ructf.org, is in DigitalOcean: the A record should point on the Cloud box, the records teamN will be created in this zone during the proccess of team image creation. The domain names are used in VPN configs that console gives to the participants to connect to their team router. The team router, in its turn, connects to the central VPN server using the configs that are were created previously. The DigitalOcean token (used for DNS only) is stored secretly, never in git: ```echo 'DO_TOKENS = {"ctfcup": "dop_v1_XXX"}' > cloud_master/files/api_srv/do_tokens.py```.

To communicate with Yandex Cloud API, a service account of the folder is needed (roles compute.admin, vpc.admin, iam.serviceAccounts.user) with an authorized key: ```yc iam key create --service-account-name <name> --output cloud_master/files/api_srv/ya_key.json```. The key should be stored secretly and never be commited in git (it is in .gitignore). Put the folder id into FOLDER_ID of cloud\_master/files/api\_srv/ya\_settings.py.

To communicate with team routers, the SSH key pair is needed. it can be created with the following command: ```ssh-keygen -N "" -f cloud_master/files/api_srv/do_deploy_key```. The public key goes to the routers with their user-data. The public keys of the orgs (every VM and router) are in cloud\_master/files/api\_srv/admin\_keys.pub, one per line.

To test the key execute ```python3 cloud_master/files/api_srv/list_all_images.py```.


#### Generate Configs ####

To generate configs, execute: ```./init_cloud.sh <vpn_ip> <vpn_domain>```

For example: ```./init_cloud.sh 188.166.118.28 cloud.ructf.org```

The script patches an IP address in 'inventory.cfg' file and domain name in 'cloud_master/files/api_srv/ya_settings.py', in gen/gen_conf_client_entergame_prod.py, in cloud_master/files/wsgi/cloudapi.wsgi, in cloud_master/files/apache2/000-default.conf and cloud_master/files/nginx/cloud files.


After that, it generates a directory with init cloud state and copies it in cloud_master/files/api_srv/db_init_state_prod. Every subdirectory in this directory contains cloud state for single team. The states of cloud, VPN configs, root password and its hash, hash of the team token.

The proccess of config generation can take about 30 minutes.

The team tokens are in "gen/tokens_prod" directory. They should be sent to participants before the game.


#### Obtain the SSL Certificates ####

The cloud is accessed by the browser with https protocol, so it need valid certificates. The easiest way to obtain them is to log in on the cloud host with SSH, make sure that its domain name resolves to its IP address, and execute these commands, replacing cloud.ructf.org with your domain:

```
apt update && apt install certbot
certbot -d cloud.ructf.org certonly
```

Now copy the contents of file ```/etc/letsencrypt/archive/<your_domain>/fullchain1.pem``` from remote host to ```cloud_master/files/nginx/cert_cloud.pem``` on your local machine and file ```/etc/letsencrypt/archive/<your_domain>/privkey1.pem``` to ```cloud_master/files/nginx/key_cloud.pem```.

Also the file dhparams_cloud.pem should be generated. This can be done with a ```openssl dhparam -out cloud_master/files/nginx/dhparams_cloud.pem 4096``` command. This takes about 10 minutes.

The last thing to do for the webserver is to set up the password for cloud console to protect it from team access before the competition starts:
```htpasswd -c cloud_master/files/apache2/htpasswd cloud```


#### Router and Service Images ####

Both team VMs: vulnerable VMs and router VM are created from images (packer, ../../vuln_images/). The router image is made once: ../../vuln_images/router/router.pkr.hcl (openvpn, iptables-persistent, forwarding, sshd with the root password). Teams have root on their router (it is the gateway between their vms and the game network), so the image must not contain anything secret: the router gets only the configs of its team from the cloud (server_outside and game_network).

The service images are built per service version by the build-service-image workflow (or by hand, see ../../vuln_images/README.md): the docker images of the service are baked in, the team VMs have no public address.

The ids: the router image goes to ROUTER\_IMAGE in cloud\_master/files/api\_srv/ya\_settings.py, the service images to cloud\_master/files/api\_srv/vulnimages.json (`<service>` — the image new and restored VMs get, `<service>_vN` — for reference; the workflow writes them). ```python3 cloud_master/files/api_srv/list_all_images.py``` lists the images and what points to them.

#### Deploy Cloud Master Role ####

To deploy Cloud master role, run ```ansible-playbook cloud_master.yaml```

This command will set up the remote server.

The directory "db_init_state_prod" in /cloud/backend should be renamed to "db" after the deploy on the remote host. This was made to protect database from accidental redeploy.

#### Preparing the Cloud for Game

Before the game, the init state directory should be renamed or copied to db directory on the cloud master host. This was made to prevent db corruption on ansible runs: ```rsync -a /cloud/backend/db_init_state_prod/ /cloud/backend/db```

The web interface is protected by additional password, which guarantees that only orgs can enter the commands in the console. Just few minutes before the game starts, this password should be removed. This can be done by commenting "Require valid-user" and uncommenting "#Require all granted" lines in /etc/apache2/sites-enabled/000-default.conf file and executing ```systemctl restart apache2```

Before removing the password the cloud should be in the initial state, if some test teams were created before the competition, they should be removed.

The cloud console should be reachable with browser by domain name

#### Administering the Cloud on the Game ####


Most scripts are in /cloud/backend directory on the cloud master server.

Some useful commands, for team 10 and the service VM 4 (to use them on other teams replace 10 with something else)

```
./create_team_instance.py 10 4             # creates the network, the router and the service vm 4 (closed)
./make_vm_available.py 10 4                # gives the vm to the team (security group team10-sg)
./make_vm_unavailable.py 10 4              # takes it back (the default group of the network: nothing in)
./isolate_network.py 10                    # disconnects the team from the central router (needed before deleting)
./open_network.py 10                       # connects the team to the central router
./delete_team_instance_vm.py 10 4          # deletes the vm and its snapshots (not recovable)
./delete_team_instance_net.py 10           # deletes the team router and network (not recovable)
./reboot_vm.py 10 4                        # reboots the vm
./change_router_ip.py 10                    # a new public address for the router (the old one is blocked
                                           # somewhere: https://cheburcheck.ru/) and DNS team10 to it
./list_team_instances.py                   # get states of all VMs
./check_cloud_state.py                     # compare the state in local db and Yandex Cloud (DNS: DigitalOcean)
./list_snapshots.py 10 4                   # list snapshots for team
./take_snapshot.py 10 4 somename           # take the snapshot
./restore_vm_from_snapshot.py 10 4 somename  # restore (recreate) from snapshot, "init" for the image
```

#### If Something Goes Wrong ####

The cloud console webserver error logs are available on /var/log/apache2/error.log. They contain commands entered by teams and their status.

The database for team is available in /cloud/backend/db/teamX directory, where X is the team number. The tasks.log file contains information about all tasks initiated by the team, the detailed log about every operation is available in files like task_create_vm.out, where create_vm is the action name.

#### After The Game ####

Do not forget to remove all vms created for teams and their snapshots to prevent overbilling.
