"""Generate and validate the synthetic Python-to-Nimbus fixture."""
import base64
import importlib.util
import json
import sys
import time
from pathlib import Path
from jwcrypto import jwk, jwe
from cryptography.hazmat.primitives import serialization

spec = importlib.util.spec_from_file_location("pair_reader", Path(__file__).with_name("pair-reader.py"))
pair = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pair)
key = jwk.JWK.generate(kty="RSA", size=3072)
private = serialization.load_pem_private_key(key.export_to_pem(private_key=True, password=None), password=None)
enc = lambda b: base64.urlsafe_b64encode(b).decode().rstrip("=")
spki = enc(private.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo))
now = 1893456000
origin = "https://archive.invalid/"
request = dict(v=1, origin=origin, account="fixture", zone="Europe/Sofia", vpn=True,
               nonce=enc(bytes(range(32))), exp=now + 300, spki=spki)
public, public_key, _ = pair.validate(json.dumps(request), origin, "fixture", now)
response = pair.encrypt(public, public_key, b"synthetic-only", now)
decoded = jwe.JWE(algs=["RSA-OAEP-256", "A256GCM"])
decoded.deserialize(response.decode(), key)
assert json.loads(decoded.payload)["token"] == "synthetic-only"
for altered in [dict(request, vpn=False), dict(request, account="other"), dict(request, exp=now)]:
    try:
        pair.validate(json.dumps(altered), origin, "fixture", now)
    except ValueError:
        continue
    raise AssertionError("invalid request accepted")
if "--write-fixture" in sys.argv:
    data = dict(request=request, response=response.decode(), private=enc(private.private_bytes(
        serialization.Encoding.DER, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())))
    Path("app/src/test/resources/pairing/synthetic.json").write_text(json.dumps(data, indent=2) + "\n")
print("Synthetic pairing helper round-trip and negative controls passed.")
