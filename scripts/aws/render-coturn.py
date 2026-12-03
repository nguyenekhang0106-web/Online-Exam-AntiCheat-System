#!/usr/bin/python3
"""Render the private Coturn configuration before each EC2 service start."""
import ipaddress
import os
import pathlib
import tempfile
import urllib.request
import grp

open_local = urllib.request.build_opener(urllib.request.ProxyHandler({})).open
imds = 'http://169.254.169.254/latest/'
with open_local(urllib.request.Request(imds + 'api/token', method='PUT',
                headers={'X-aws-ec2-metadata-token-ttl-seconds': '60'}), timeout=4) as response:
    token = response.read().decode()

def metadata(key):
    req = urllib.request.Request(imds + 'meta-data/' + key, headers={'X-aws-ec2-metadata-token': token})
    with open_local(req, timeout=4) as response:
        return response.read().decode().strip()

if metadata('instance-id') != 'i-029e2e23717efcf26':
    raise SystemExit('Wrong EC2 instance')
public = ipaddress.IPv4Address(metadata('public-ipv4'))
private = ipaddress.IPv4Address(metadata('local-ipv4'))
if not public.is_global or not private.is_private:
    raise SystemExit('Unexpected EC2 address mapping')
env = pathlib.Path('/etc/online-exam/production.env').read_text().splitlines()
secret, = [line.partition('=')[2] for line in env if line.startswith('ONLINE_EXAM_TURN_SECRET=')]
if len(secret) != 64 or any(c not in '0123456789abcdef' for c in secret):
    raise SystemExit('TURN secret missing or invalid')
settings = f"""listening-port=3478
listening-ip={private}
relay-ip={private}
external-ip={public}/{private}
min-port=49160
max-port=49175
realm=dut-online-exam.duckdns.org
fingerprint
use-auth-secret
static-auth-secret={secret}
stale-nonce=600
max-allocate-lifetime=600
user-quota=8
total-quota=16
max-bps=80000
bps-capacity=640000
no-cli
no-tls
no-dtls
no-tcp-relay
no-multicast-peers
no-software-attribute
log-file=syslog
"""
for cidr in ('0.0.0.0/8', '10.0.0.0/8', '100.64.0.0/10', '127.0.0.0/8',
             '169.254.0.0/16', '172.16.0.0/12', '192.0.0.0/24', '192.168.0.0/16',
             '198.18.0.0/15', '224.0.0.0/4', '240.0.0.0/4', '::/0'):
    network = ipaddress.ip_network(cidr)
    settings += f'denied-peer-ip={network.network_address}-{network.broadcast_address}\n'
dest = pathlib.Path('/run/online-exam-coturn/turnserver.conf')
with tempfile.NamedTemporaryFile(mode='w', dir=dest.parent, delete=False) as f:
    f.write(settings)
    os.fchown(f.fileno(), 0, grp.getgrnam('turnserver').gr_gid)
    os.fchmod(f.fileno(), 0o640)
os.replace(f.name, dest)
