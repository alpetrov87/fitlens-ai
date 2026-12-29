#!/usr/bin/env python3
"""Offline owner helper. Requires jwcrypto. Reads an existing token from a protected file."""
import argparse
import base64
import hashlib
import json
import os
import re
import stat
import time
from pathlib import Path
from urllib.parse import urlsplit
from zoneinfo import ZoneInfo
from jwcrypto import jwe, jwk


def bounded(path, limit, protected=False):
    with open(path, "rb") as source:
        info = os.fstat(source.fileno())
        if not stat.S_ISREG(info.st_mode) or protected and (
            info.st_mode & 0o077 or info.st_uid != os.geteuid()
        ):
            raise ValueError("file permissions")
        data = source.read(limit + 1)
        if len(data) > limit:
            raise ValueError("file too large")
        return data


def fingerprint(data):
    return hashlib.sha256(data).hexdigest()[:32]


def unique(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("duplicate fields")
    return result


def validate(raw, origin, account, now):
    request = json.loads(raw, object_pairs_hook=unique)
    if set(request) != {"v", "origin", "account", "zone", "vpn", "nonce", "exp", "spki"}:
        raise ValueError("unsupported request")
    url = urlsplit(origin)
    if (url.scheme != "https" or not url.hostname or url.username is not None
            or url.path != "/" or url.query or url.fragment or request["origin"] != origin
            or request["account"] != account or not re.fullmatch(r"[A-Za-z0-9._-]{1,80}", account)):
        raise ValueError("origin or account mismatch")
    if (type(request["v"]) is not int or request["v"] != 1 or request["vpn"] is not True
            or type(request["exp"]) is not int or not now < request["exp"] <= now + 300
            or not re.fullmatch(r"[A-Za-z0-9_-]{43}", request["nonce"])
            or not re.fullmatch(r"[A-Za-z0-9_-]{550,650}", request["spki"])):
        raise ValueError("invalid or expired request")
    ZoneInfo(request["zone"])
    der = base64.urlsafe_b64decode(request["spki"] + "===")
    pem = b"-----BEGIN PUBLIC KEY-----\n" + base64.encodebytes(der) + b"-----END PUBLIC KEY-----\n"
    key = jwk.JWK.from_pem(pem)
    if key.get("kty") != "RSA" or len(base64.urlsafe_b64decode(key.get("n") + "===")) != 384:
        raise ValueError("unexpected key")
    return request, key, fingerprint(der)


def encrypt(request, key, token, now):
    if not now < request["exp"] or not re.fullmatch(rb"[A-Za-z0-9._~+/-]+=*", token):
        raise ValueError("invalid reader credential or deadline")
    payload = {k: v for k, v in request.items() if k != "spki"}
    payload.update(token=token.decode("ascii"), exp=min(request["exp"], now + 180))
    response = jwe.JWE(json.dumps(payload).encode(),
                       protected={"alg": "RSA-OAEP-256", "enc": "A256GCM"},
                       algs=["RSA-OAEP-256", "A256GCM"])
    response.add_recipient(key)
    return response.serialize(compact=True).encode("ascii")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--request", required=True, type=Path)
    parser.add_argument("--origin", required=True)
    parser.add_argument("--account", required=True)
    parser.add_argument("--token-file", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    request, key, device = validate(bounded(args.request, 4096), args.origin, args.account, int(time.time()))
    print("Device fingerprint:", device)
    print("Compare this fingerprint on your phone. Confirm that the protected file contains the dedicated read-only token for the expected origin/account and that it is unexpired.")
    if input("Type PAIR to continue: ") != "PAIR":
        return
    token = bounded(args.token_file, 4097, protected=True).strip(b"\r\n")
    if len(token) > 4096:
        raise ValueError("token length")
    ciphertext = encrypt(request, key, token, int(time.time()))
    fd = os.open(args.output, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    with os.fdopen(fd, "wb") as file:
        file.write(ciphertext)
    print("Encrypted response fingerprint:", fingerprint(ciphertext))


if __name__ == "__main__":
    try:
        main()
    except Exception:
        raise SystemExit("Pairing failed. Check request, owner file permissions, origin/account and deadline.") from None
