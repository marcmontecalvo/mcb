"""Explicit maintainer operation: rewrites ``config/dependencies.lock.json`` for a
Minecraft version and points the Gradle wrappers at the Gradle it pins. Normal setup
consumes the committed lock.

    uv run --locked python scripts/resolve-dependencies.py --minecraft 26.4.1 \\
        --carpet v26.4.1

Fabric Loader, Fabric API, the installer, Loom and Gradle are the newest stable ones
unless named. The JDKs stay as pinned: running servers use them from the shared runtime.
"""

import argparse
import hashlib
import io
import json
import re
import subprocess
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

from mclab.paths import RUNTIME

ROOT = Path(__file__).resolve().parents[1]
CACHE = RUNTIME / "downloads"
LOCK = ROOT / "config" / "dependencies.lock.json"
FABRIC = "https://maven.fabricmc.net/net/fabricmc"
META = "https://meta.fabricmc.net/v2/versions"


def fetch(url):
    # curl, not urllib: Python on Windows trusts the system store's expired copy of the
    # root GitHub's certificate chains to and refuses a certificate that is valid.
    command = ["curl", "-fsSL", "--retry", "3", "-A", "mclab/0.1", url]
    return subprocess.run(command, check=True, capture_output=True).stdout


def fetch_json(url):
    return json.loads(fetch(url))


def artifact(name, url, algorithm="sha256", expected=None):
    path = CACHE / name
    data = path.read_bytes() if path.exists() else fetch(url)
    digest = hashlib.new(algorithm, data).hexdigest()
    if expected and digest != expected:
        raise ValueError(f"Checksum mismatch: {name}")
    if not path.exists():
        path.write_bytes(data)
    return {
        "name": name,
        "url": url,
        "sha256": hashlib.sha256(data).hexdigest(),
        "size": len(data),
    }


def maven_versions(path):
    found = ET.fromstring(fetch(f"{FABRIC}/{path}/maven-metadata.xml"))
    return [version.text for version in found.findall(".//version")]


def newest_stable(url):
    return next(entry for entry in fetch_json(url) if entry["stable"])["version"]


def newest_loom():
    released = [
        v for v in maven_versions("fabric-loom") if re.fullmatch(r"\d+\.\d+\.\d+", v)
    ]
    return max(released, key=lambda v: tuple(int(part) for part in v.split(".")))


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--minecraft", required=True)
    parser.add_argument("--carpet", required=True, help="Carpet release tag")
    parser.add_argument("--loader")
    parser.add_argument("--fabric-api")
    parser.add_argument("--loom")
    parser.add_argument("--gradle")
    args = parser.parse_args()
    CACHE.mkdir(parents=True, exist_ok=True)
    old = json.loads(LOCK.read_text())

    manifest = fetch_json(
        "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    )
    version = next(v for v in manifest["versions"] if v["id"] == args.minecraft)
    server = fetch_json(version["url"])["downloads"]["server"]
    server_name = f"minecraft-server-{args.minecraft}.jar"
    assets = {
        "minecraft_server": artifact(server_name, server["url"], "sha1", server["sha1"])
    }

    carpet_repo = "https://api.github.com/repos/gnembon/fabric-carpet"
    release = fetch_json(f"{carpet_repo}/releases/tags/{args.carpet}")
    carpet = next(a for a in release["assets"] if a["name"].endswith(".jar"))
    assets["carpet"] = artifact(
        carpet["name"],
        carpet["browser_download_url"],
        expected=carpet["digest"].removeprefix("sha256:"),
    )

    api = args.fabric_api or next(
        v
        for v in reversed(maven_versions("fabric-api/fabric-api"))
        if v.endswith(f"+{args.minecraft}")
    )
    assets["fabric_api"] = artifact(
        f"fabric-api-{api}.jar",
        f"{FABRIC}/fabric-api/fabric-api/{api}/fabric-api-{api}.jar",
    )

    loader = args.loader or newest_stable(f"{META}/loader")
    installer = newest_stable(f"{META}/installer")
    assets["fabric_launcher"] = artifact(
        f"fabric-server-launch-{args.minecraft}-{loader}.jar",
        f"{META}/loader/{args.minecraft}/{loader}/{installer}/server/jar",
    )

    assets["jdk"] = old["artifacts"]["jdk"]
    gradle = (
        args.gradle
        or fetch_json("https://services.gradle.org/versions/current")["version"]
    )
    gradle_url = f"https://services.gradle.org/distributions/gradle-{gradle}-bin.zip"
    assets["gradle"] = artifact(
        f"gradle-{gradle}-bin.zip",
        gradle_url,
        expected=fetch(gradle_url + ".sha256").decode().strip(),
    )
    assets["jdk_macos_arm64"] = old["artifacts"]["jdk_macos_arm64"]

    with zipfile.ZipFile(io.BytesIO((CACHE / server_name).read_bytes())) as jar:
        pack_version = json.loads(jar.read("version.json"))["pack_version"]
    lock = {
        "schema_version": 1,
        "minecraft": args.minecraft,
        "loader": loader,
        "fabric_installer": installer,
        "fabric_api": api,
        "loom": args.loom or newest_loom(),
        "gradle": gradle,
        "jdk_release": old["jdk_release"],
        "carpet_commit": fetch_json(f"{carpet_repo}/commits/{args.carpet}")["sha"],
        "datapack_version": pack_version,
        "artifacts": assets,
    }
    LOCK.write_text(json.dumps(lock, indent=2) + "\n", newline="\n")
    for wrapper in ROOT.glob("mcb-*/gradle/wrapper/gradle-wrapper.properties"):
        text = wrapper.read_text()
        text = re.sub(r"gradle-[\d.]+-bin\.zip", f"gradle-{gradle}-bin.zip", text)
        text = re.sub(
            r"distributionSha256Sum=\w+",
            f"distributionSha256Sum={assets['gradle']['sha256']}",
            text,
        )
        wrapper.write_text(text, newline="\n")
    print(json.dumps({k: v for k, v in lock.items() if k != "artifacts"}, indent=2))


if __name__ == "__main__":
    main()
