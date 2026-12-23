"""Checks the shipped team skins against Mojang's keys and the drawings: uv run --no-project --with pillow --with cryptography python verify_skins.py"""

import base64
import io
import json
import urllib.request
from pathlib import Path

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding
from PIL import Image

here = Path(__file__).parent
shipped = json.loads((here / "../src/main/resources/mcb/team-skins.json").read_text())
keys = [
    serialization.load_der_public_key(base64.b64decode(k["publicKey"]))
    for k in json.load(
        urllib.request.urlopen(
            "https://api.minecraftservices.com/publickeys", timeout=30
        )
    )["profilePropertyKeys"]
]
for team in ("red", "blue"):
    d = shipped[team]

    def ok(k):
        try:
            k.verify(
                base64.b64decode(d["signature"]),
                d["value"].encode(),
                padding.PKCS1v15(),
                hashes.SHA1(),
            )
            return True
        except Exception:
            return False

    assert any(ok(k) for k in keys), team + ": no Mojang key matches"
    v = json.loads(base64.b64decode(d["value"]))
    url = v["textures"]["SKIN"]["url"].replace("http:", "https:")
    assert url.startswith("https://textures.minecraft.net/texture/")
    got = Image.open(
        io.BytesIO(urllib.request.urlopen(url, timeout=30).read())
    ).convert("RGBA")
    same = (
        got.tobytes()
        == Image.open(here / f"{team}-team-skin.png").convert("RGBA").tobytes()
    )
    print(team, "signature valid; pixels same:", same, "|", d["source"])
