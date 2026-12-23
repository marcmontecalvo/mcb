"""Checks the shipped team skins against Mojang's keys and the drawings.

uv run --no-project --with pillow --with cryptography python verify_skins.py
"""

import base64
import io
import json
import urllib.request
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding
from PIL import Image

HERE = Path(__file__).parent
SHIPPED = HERE / "../src/main/resources/mcb/team-skins.json"
KEYS = "https://api.minecraftservices.com/publickeys"
TEXTURES = "https://textures.minecraft.net/texture/"


def fetch(url: str) -> bytes:
    with urllib.request.urlopen(url, timeout=30) as reply:
        return reply.read()


def signed_by(key, skin: dict) -> bool:
    signature = base64.b64decode(skin["signature"])
    try:
        key.verify(signature, skin["value"].encode(), padding.PKCS1v15(), hashes.SHA1())
    except InvalidSignature:
        return False
    return True


keys = [
    serialization.load_der_public_key(base64.b64decode(k["publicKey"]))
    for k in json.loads(fetch(KEYS))["profilePropertyKeys"]
]
for team, skin in json.loads(SHIPPED.read_text()).items():
    assert any(signed_by(k, skin) for k in keys), f"{team}: no Mojang key matches"
    said = json.loads(base64.b64decode(skin["value"]))
    url = said["textures"]["SKIN"]["url"].replace("http:", "https:")
    assert url.startswith(TEXTURES), url
    got = Image.open(io.BytesIO(fetch(url))).convert("RGBA")
    drawn = Image.open(HERE / f"{team}-team-skin.png").convert("RGBA")
    assert got.tobytes() == drawn.tobytes(), f"{team}: not the picture drawn here"
    print(team, "signature valid, same picture |", skin["source"])
