"""Lab server instances for recording threads: create, list and remove.

Several threads can each run their own Minecraft server at once. An instance is a
named runtime (``<shared runtime>/instances/<name>``: its world, installed mods,
logs, pid and lock files) with its own game, bridge, lab and supervisor ports.
Downloads and toolchains stay shared. Select one with ``MCLAB_INSTANCE=<name>``
(``mclab instance create <name>`` prints the command); the ``lab`` instance is the
original single server and is never created or removed here.
Docs: docs/LAB_OPERATIONS.md "Several servers at once"."""

import re
import shutil
import socket
from collections.abc import Callable
from pathlib import Path

from mclab import paths

DEFAULT_HEAP_GB = 3
PORT_KEYS = ("game_port", "bridge_port", "lab_port", "supervisor_port")
# First port tried per key; each new instance takes the next free slot above the
# ports already configured, so instances never meet on a port.
BASES = {
    "game_port": 25580,
    "bridge_port": 8800,
    "lab_port": 8900,
    "supervisor_port": 9000,
}
_NAME = re.compile(r"[a-z][a-z0-9-]{0,15}")


def port_free(port: int) -> bool:
    """True when nothing listens on (or holds) the loopback port."""
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        return sock.connect_ex(("127.0.0.1", port)) != 0


def _configured(root: Path) -> list[dict]:
    """Every config a name resolves to: the lab, the repo's, and the created ones."""
    found = [root / "config/lab.json"]
    found += sorted((root / "config/instances").glob("*.json"))
    found += sorted((paths.shared_runtime(root) / "instances").glob("*/config.json"))
    out = []
    for file in found:
        try:
            out.append(paths.read_json(file))
        except (OSError, ValueError):
            continue
    return out


def _used_ports(root: Path) -> set[int]:
    used = set()
    for value in _configured(root):
        used.update(
            v for k, v in value.items() if k.endswith("_port") and isinstance(v, int)
        )
    return used


def create(
    name: str,
    *,
    root: Path = paths.ROOT,
    heap_gb: int = DEFAULT_HEAP_GB,
    free: Callable[[int], bool] = port_free,
) -> dict:
    """Write ``<shared runtime>/instances/<name>/config.json`` with ports no other
    config uses and nothing is listening on, and return it."""
    if name == paths.LAB_INSTANCE:
        raise ValueError("The name 'lab' is reserved for the original server")
    if not _NAME.fullmatch(name):
        raise ValueError(f"Invalid instance name {name!r}: use [a-z][a-z0-9-]{{0,15}}")
    home = paths.shared_runtime(root) / "instances" / name
    if (home / "config.json").exists() or (
        root / "config/instances" / f"{name}.json"
    ).exists():
        raise ValueError(f"Instance {name!r} exists")
    value = paths.read_json(root / "config/lab.json")
    value.pop("companion_port", None)
    value["lab_mod"] = True
    value["heap_gb"] = heap_gb
    taken = _used_ports(root)
    for key in PORT_KEYS:
        port = BASES[key]
        while port in taken or not free(port):
            port += 1
        value[key] = port
        taken.add(port)
    paths.write_json(home / "config.json", value)
    return value


def listing(*, root: Path = paths.ROOT) -> list[dict]:
    """Every instance (the lab first) with its ports and runtime folder."""
    rows = [_row(paths.LAB_INSTANCE, root)]
    seen = {paths.LAB_INSTANCE}
    names = [p.stem for p in (root / "config/instances").glob("*.json")]
    names += [
        p.parent.name
        for p in (paths.shared_runtime(root) / "instances").glob("*/config.json")
    ]
    for name in sorted(set(names) - seen):
        rows.append(_row(name, root))
    return rows


def _row(name: str, root: Path) -> dict:
    where = paths.instance_paths(name, root)
    try:
        ports = {
            k: v
            for k, v in paths.read_json(where.config_file).items()
            if k.endswith("_port")
        }
    except (OSError, ValueError):
        ports = {}
    return {"name": name, "runtime": str(where.runtime), "ports": ports}


def running(name: str, root: Path = paths.ROOT) -> bool:
    """True while the instance's supervisor process is alive."""
    from mclab import server

    try:
        pid = paths.read_json(paths.instance_paths(name, root).state).get("pid")
    except (OSError, ValueError):
        return False
    return isinstance(pid, int) and server.pid_alive(pid)


def remove(
    name: str,
    *,
    root: Path = paths.ROOT,
    is_running: Callable[[str], bool] | None = None,
) -> None:
    """Delete a created instance's runtime folder (world and mods included)."""
    if name == paths.LAB_INSTANCE or not _NAME.fullmatch(name):
        raise ValueError(f"Cannot remove instance {name!r}")
    home = paths.shared_runtime(root) / "instances" / name
    if not (home / "config.json").exists():
        raise ValueError(f"No created instance {name!r} (repo instances stay)")
    alive = is_running or (lambda n: running(n, root))
    if alive(name):
        raise RuntimeError(f"Instance {name!r} is running: stop its server first")
    shutil.rmtree(home)
