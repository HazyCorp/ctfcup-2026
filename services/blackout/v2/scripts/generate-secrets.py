#!/usr/bin/env python3
"""Prepare deployment secrets and optionally rotate the OIDC signing key."""

import argparse
import base64
import fcntl
import hashlib
import json
import os
import re
from pathlib import Path
import secrets
import subprocess
import tempfile
import time


RETENTION = 48 * 60 * 60


def atomic(path, data, directory_fd):
    fd, name = tempfile.mkstemp(prefix='.prepare-', dir=path.parent)
    try:
        with os.fdopen(fd, 'wb') as f:
            f.write(data)
            f.flush()
            os.fsync(f.fileno())
        os.replace(name, path)
        os.fsync(directory_fd)
    finally:
        if os.path.exists(name):
            os.unlink(name)


def signing_key():
    return subprocess.check_output(
        ['openssl', 'genpkey', '-algorithm', 'RSA', '-pkeyopt', 'rsa_keygen_bits:2048'],
        stderr=subprocess.DEVNULL,
    ).decode()


def public_key(pem, previous):
    public_pem = subprocess.check_output(
        ['openssl', 'pkey', '-pubout'], input=pem.encode(), stderr=subprocess.DEVNULL,
    )
    details = subprocess.check_output(
        ['openssl', 'rsa', '-pubin', '-noout', '-modulus', '-text'],
        input=public_pem, stderr=subprocess.DEVNULL,
    ).decode('ascii')
    modulus = re.search(r'^Modulus=([A-Fa-f0-9]+)$', details, re.MULTILINE)
    exponent = re.search(r'^Exponent:\s*(\d+)', details, re.MULTILINE)
    if not modulus or not exponent:
        raise ValueError('Expected RSA public parameters')
    raw = bytes.fromhex(modulus[1])
    n = base64.urlsafe_b64encode(raw).decode().rstrip('=')
    e_value = int(exponent[1])
    e = base64.urlsafe_b64encode(e_value.to_bytes((e_value.bit_length() + 7) // 8, 'big')).decode().rstrip('=')
    kid = previous['kid'] if previous and previous['n'] == n else hashlib.sha256(raw).hexdigest()[:24]
    return {'kty': 'RSA', 'use': 'sig', 'alg': 'RS256', 'kid': kid, 'n': n, 'e': e}


def legacy_bundle(root, now):
    key = root / 'oidc-key'
    jwks = root / 'oidc-jwks'
    history = root / 'oidc-retired.json'
    published = json.loads(jwks.read_bytes())['keys'] if jwks.exists() else []
    retired = json.loads(history.read_bytes()) if history.exists() else []
    if not key.exists() and (published or retired):
        raise ValueError('Missing legacy signing key')
    pem = key.read_text() if key.exists() else signing_key()
    current = public_key(pem, published[0] if published else None)
    # Preserve original deadlines, including expired entries. Older layouts or
    # interrupted legacy rotations may have published keys without a deadline.
    known = {(r['jwk']['kid'], r['jwk']['n']) for r in retired}
    for jwk in published:
        if jwk['n'] != current['n'] and (jwk['kid'], jwk['n']) not in known:
            retired.append({'jwk': jwk, 'retire_after': now + RETENTION})
    return {'private_key': pem, 'current': current, 'retired': retired}


def prepare(root, directory_fd, rotate, legacy_active_jwks):
    # The directory flock also covers initialization of the independent secrets.
    fcntl.flock(directory_fd, fcntl.LOCK_EX)
    os.fchmod(directory_fd, 0o700)
    for path in root.glob('.prepare-*'):
        path.unlink()  # private temporary file left by a terminated writer
    for name in ('postgres-password', 'api-password', 'jobs-password', 'attachment-wrap-key',
                 'metrics-token', 'demo-password'):
        path = root / name
        if not path.exists():
            atomic(path, secrets.token_hex(32).encode(), directory_fd)
        else:
            raw = path.read_bytes()
            value = raw[:-1] if raw.endswith(b'\n') else raw
            if not value or b'\n' in value or b'\r' in value or b'\0' in value:
                raise ValueError(f'Invalid deployment secret: {name}')
            path.chmod(0o600)

    bundle_file = root / 'oidc-bundle'
    now = int(time.time())
    previous = bundle_file.read_bytes() if bundle_file.exists() else None
    bundle = json.loads(previous) if previous is not None else legacy_bundle(root, now)
    actual = public_key(bundle['private_key'], bundle['current'])
    if actual != bundle['current']:
        # Older releases hard-coded the usual exponent for imported keys.
        if {**actual, 'e': 'AQAB'} != bundle['current']:
            raise ValueError('Inconsistent signing key bundle')
        bundle['current'] = actual
    # Seed the public activation journal before publishing the first tracked bundle.
    # After initialization the API owns its contents. Preparation can run while the
    # previous API still signs tokens and makes no change to its retirement deadline.
    journal = root / 'oidc-activation'
    journal.mkdir(mode=0o700, exist_ok=True)
    state = journal / 'state.json'
    if not state.exists():
        if bundle.get('activation_tracked'):
            raise ValueError('Missing OIDC activation journal; restore .secrets/oidc-activation')
        active = bundle['current']
        if legacy_active_jwks is not None:
            # A legacy API may still be signing with an earlier mounted generation.
            # Its private runtime JWKS file contains only the active public key.
            [published] = json.load(legacy_active_jwks)['keys']
            if (published.get('kty'), published.get('alg')) != ('RSA', 'RS256') or not all(
                isinstance(published.get(field), str) and published[field] for field in ('kid', 'n', 'e')
            ):
                raise ValueError('Invalid active public JWK from legacy API')
            if published['n'] != active['n'] or published['kid'] != active['kid']:
                active = {key: published[key] for key in ('kty', 'alg', 'kid', 'n', 'e')}
                active['use'] = 'sig'
        state_fd = os.open(journal, os.O_RDONLY | os.O_DIRECTORY)
        try:
            atomic(state, json.dumps({'current': active, 'retired': bundle['retired']}).encode(), state_fd)
        finally:
            os.close(state_fd)
    bundle['activation_tracked'] = True
    bundle['retired'] = [r for r in bundle['retired'] if r['retire_after'] > now]
    if rotate:
        bundle['retired'].append({'jwk': bundle['current'], 'retire_after': now + RETENTION})
        bundle['private_key'] = signing_key()
        bundle['current'] = public_key(bundle['private_key'], None)

    data = json.dumps(bundle).encode()
    if data != previous:
        atomic(bundle_file, data, directory_fd)
    else:
        bundle_file.chmod(0o600)
    # The new bundle is durable first. A retry always uses the committed state.
    for name in ('oidc-key', 'oidc-jwks', 'oidc-retired.json'):
        (root / name).unlink(missing_ok=True)
    os.fsync(directory_fd)


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--directory', type=Path, default=Path(__file__).resolve().parents[1] / '.secrets')
parser.add_argument('--rotate-oidc', action='store_true')
parser.add_argument('--legacy-active-jwks', type=argparse.FileType('r'), metavar='PATH',
                    help='initialize with the running legacy API’s active public JWKS; use - for stdin')
args = parser.parse_args()
os.umask(0o077)
args.directory.mkdir(exist_ok=True, parents=True, mode=0o700)
directory_fd = os.open(args.directory, os.O_RDONLY | os.O_DIRECTORY)
try:
    prepare(args.directory, directory_fd, args.rotate_oidc, args.legacy_active_jwks)
finally:
    os.close(directory_fd)
print('Deployment secrets ready.')
