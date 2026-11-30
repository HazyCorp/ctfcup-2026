# Where the images are built and kept in Yandex Cloud (not secret; the key of the builder is a separate file).
# packer loads *.auto.pkrvars.hcl from the template dir; install.sh puts it into the builder's template copy.
folder_id = "b1ge0i4gf459qsjae024" # devijoe-cloud, folder default
# a subnet without a 0.0.0.0/0 route (the build VM needs its public address): default-ru-central1-a of network default
subnet_id = "e9bc2j6jn511j9jr3lj7"
# ctf-builder-sg in network default: in TCP 22 only from the CI runner 161.35.95.249, out anything
security_group_id = "enphe8s6c3siplbq3i1u"
zone              = "ru-central1-a"
