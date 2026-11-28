#!/bin/bash

mkdir -p /home/dump/big
cd /home/dump/big
# files of a previous run left unrotated (the service stopped in the middle of a file): tcpdump -C starts again from
# "dump" and would overwrite them
for f in dump dump[0-9]*; do
    [ -f "$f" ] && /home/dump/rotate_dump.sh "$f"
done
chown -R dump:dump /home/dump
exec tcpdump -B 1000000 -s 0 -w dump -n -i nflog:1 -C 100 -z '/home/dump/rotate_dump.sh' -Z dump
