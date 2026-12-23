"""Project-scoped configuration and content hashes."""

import hashlib
import json
import os
import re
import socket
import time
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def shared_runtime(root: Path = ROOT, env: dict | None = None) -> Path:
    """The ``runtime`` folder every checkout of this repository shares: toolchains,
    downloads, the gradle cache and the named instances. A linked git worktree has no
    runtime of its own, so it uses the main checkout's (read from the worktree's
    ``.git`` file); ``MCLAB_SHARED_RUNTIME`` overrides."""
    env = os.environ if env is None else env
    if env.get("MCLAB_SHARED_RUNTIME"):
        return Path(env["MCLAB_SHARED_RUNTIME"])
    marker = root / ".git"
    if marker.is_file():
        text = marker.read_text(encoding="utf-8", errors="replace").strip()
        if text.startswith("gitdir:"):
            gitdir = Path(text.split(":", 1)[1].strip())
            if gitdir.parent.name == "worktrees":  # <main>/.git/worktrees/<name>
                return gitdir.parent.parent.parent / "runtime"
    return root / "runtime"


RUNTIME = shared_runtime()  # toolchains and downloads for every instance
LAB_INSTANCE = "lab"
_INSTANCE_NAME = re.compile(r"[a-z][a-z0-9-]{0,15}")
ARENA_INSTANCE = "arena"


def is_arena_instance(name: str | None) -> bool:
    """The arena server and any ``arena-<tag>`` copy of it host the lobby.

    The mod reads the same rule from ``-Dmclab.instance`` (``ArenaRuntime.hostsLobby``),
    so a thread can run its own arena server beside the shared one."""
    return bool(name) and (
        name == ARENA_INSTANCE or name.startswith(ARENA_INSTANCE + "-")
    )


@dataclass(frozen=True)
class InstancePaths:
    """Every per-instance file location. The lab keeps its historical layout."""

    name: str
    config_file: Path
    runtime: Path  # supervisor.json, launch.lock, logs, mod-build.json
    server: Path
    arena_lock_name: str  # file under results/

    @property
    def state(self) -> Path:
        return self.runtime / "supervisor.json"

    @property
    def launch_lock(self) -> Path:
        return self.runtime / "launch.lock"

    @property
    def supervisor_log(self) -> Path:
        return self.runtime / "supervisor.log"

    @property
    def console_log(self) -> Path:
        return self.runtime / "server-console.log"

    @property
    def mod_build(self) -> Path:
        return self.runtime / "mod-build.json"

    @property
    def companion_log(self) -> Path:
        return self.runtime / "companion-host.log"


def instance_paths(name: str | None, root: Path = ROOT) -> InstancePaths:
    """Resolve an instance name ("" / None / "lab" = the lab) to its locations."""
    name = name or LAB_INSTANCE
    if name == LAB_INSTANCE:
        runtime = root / "runtime"
        return InstancePaths(
            name, root / "config/lab.json", runtime, runtime / "server", ".arena.lock"
        )
    if not _INSTANCE_NAME.fullmatch(name):
        raise ValueError(f"Invalid MCLAB_INSTANCE {name!r}: use [a-z][a-z0-9-]{{0,15}}")
    runtime = shared_runtime(root) / "instances" / name
    config_file = root / "config/instances" / f"{name}.json"
    if not config_file.exists() and (runtime / "config.json").exists():
        config_file = runtime / "config.json"  # made by ``mclab instance create``
    return InstancePaths(
        name,
        config_file,
        runtime,
        runtime / "server",
        f".arena-{name}.lock",
    )


INSTANCE = instance_paths(os.environ.get("MCLAB_INSTANCE"))
SERVER = INSTANCE.server
INSTANCE_RUNTIME = INSTANCE.runtime
# Two independent server mods: the body (nervous system) and the lab (courses, scoring).
MODS = ("mcb-body", "mcb-lab")
# Pure decision logic shipped inside the body jar; units as in mcb-core/settings.gradle.
CORE = "mcb-core"
CORE_UNITS = (
    "base",
    "route",
    "reach",
    "nav",
    "trees",
    "building",
    "supply",
    "sim",
    "gather",
    "companion",
    "combat",
    "arena",
    "creative",
    "chat",
)
# Source-bound inputs archived with evidence and hashed for provenance.
MOD_SOURCES = (
    tuple(f"{mod}/src" for mod in MODS)
    + tuple(f"{mod}/build.gradle" for mod in MODS)
    + tuple(f"{CORE}/{unit}/src" for unit in CORE_UNITS)
    + (f"{CORE}/build.gradle",)
)


def read_json(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def write_json(path: Path, value: object) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        json.dumps(value, indent=2, sort_keys=True) + "\n", encoding="utf-8"
    )


# Windows refuses to replace a file another process holds open without delete
# sharing (``ERROR_ACCESS_DENIED``): Defender and the search indexer open a file
# that was just written to scan it. The scan lets go within milliseconds, so the
# swap is tried again for up to 0.8 s and then fails loudly.
REPLACE_TRIES = 40
REPLACE_WAIT_S = 0.02


def replace_file(source: Path | str, target: Path | str) -> None:
    """``os.replace`` that waits out a brief open handle on ``target``.

    A last ``PermissionError`` is raised with ``source`` left in place for the
    caller to drop; any other error is raised at once."""
    for attempt in range(REPLACE_TRIES):
        try:
            os.replace(source, target)
            return
        except PermissionError:
            if attempt == REPLACE_TRIES - 1:
                raise
            time.sleep(REPLACE_WAIT_S)


def digest(value: object) -> str:
    return hashlib.sha256(json.dumps(value, sort_keys=True).encode()).hexdigest()


def config_ports(value: dict) -> list[str]:
    """Names of the port keys this instance's config must define."""
    keys = ["game_port", "bridge_port", "supervisor_port"]
    if value.get("lab_mod", True):
        keys.append("lab_port")
    if "companion_port" in value:
        keys.append("companion_port")
    return keys


def config() -> dict:
    value = read_json(INSTANCE.config_file)
    value.setdefault("lab_mod", True)
    if value["server_host"] != "127.0.0.1":
        raise ValueError("This desktop launch profile requires loopback binding")
    if not isinstance(value.setdefault("lan", False), bool):
        raise ValueError("lan is true or false (open the game port to the LAN)")
    ports = [value[key] for key in config_ports(value)]
    if len(set(ports)) != len(ports) or any(not 1024 <= p <= 65535 for p in ports):
        raise ValueError("Use distinct unprivileged game/bridge/lab/supervisor ports")
    if not 1 <= value["heap_gb"] <= 16:
        raise ValueError("Server heap must be between 1 and 16 GB")
    return value


def game_bind(settings: dict) -> str:
    """Minecraft's ``server-ip``. With ``lan`` the game port listens on every
    interface (empty), so other PCs on the network can join; this PC still joins at
    127.0.0.1. Every other port (bridge, supervisor, companion) stays loopback."""
    return "" if settings.get("lan") else settings.get("server_host", "127.0.0.1")


def _udp_probe():
    return socket.socket(socket.AF_INET, socket.SOCK_DGRAM)


def lan_ip(*, probe=_udp_probe) -> str | None:
    """This PC's address on its network: the source address of the default route
    (a UDP connect picks the route and sends nothing). None when offline."""
    sock = probe()
    try:
        sock.connect(("10.255.255.255", 1))
        address = sock.getsockname()[0]
    except OSError:
        return None
    finally:
        sock.close()
    return None if address.startswith("127.") or address == "0.0.0.0" else address


def lock() -> dict:
    return read_json(ROOT / "config/dependencies.lock.json")
