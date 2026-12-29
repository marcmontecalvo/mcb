"""The dashboard's live map: who is on a server, where they are, how they are doing
and what they carry (``players``), and the ground around them (``surface``).

Works for the three servers of the lab page: ``lab`` (the lab this dashboard runs its
missions on), ``play`` and ``arena``. Everything is read from the body bridge's
``/players``, ``/state`` and ``/surface``, which a read never consumes; ``/policy`` is
never asked. Docs: docs/LAB_UI.md "The live map".
"""

from __future__ import annotations

import json
import re
from pathlib import Path
from urllib.parse import urlencode

from mclab import paths, play_runs
from mclab.arena.client import ArenaClient, ArenaError

SERVERS = ("lab", *play_runs.SERVERS)
TIMEOUT_S = 2.0  # a stopped server must not hang the page
SURFACE_FIELDS = ("dimension", "x", "z", "cells", "step", "y")
_PLAYER = re.compile(r"[A-Za-z0-9_]{1,16}")


def known(server: str) -> str:
    """The server's name, or a ValueError for one the lab page does not have."""
    if server not in SERVERS:
        raise ValueError(f"Unknown server {server!r}: one of {', '.join(SERVERS)}")
    return server


def client_for(server: str, root: Path = paths.ROOT) -> ArenaClient:
    """A client for that server's body bridge. The lab is this dashboard's own
    instance (``MCLAB_INSTANCE``), as for the missions it starts."""
    if server == "lab":
        instance = paths.INSTANCE
    else:
        instance = paths.instance_paths(play_runs.instance_for(server), root=root)
    settings = json.loads(instance.config_file.read_text("utf-8"))
    client = ArenaClient.from_state(state_file=instance.state, settings=settings)
    client.transport.timeout = TIMEOUT_S
    return client


def _why(server: str, error: Exception) -> str:
    """Why a server could not be asked, in words for the page."""
    if isinstance(error, ArenaError):
        if error.reason == "server_not_running":
            return f"The {server} server is not running."
        if error.reason == "unreachable":
            return (
                f"The {server} server does not answer: it is stopped or starting. "
                f"({error})"
            )
        return f"Couldn't ask the {server} server: {error}"
    return f"Couldn't ask the {server} server: {error!r}"


def carried(state: dict) -> list[dict] | None:
    """What a body carries, from its ``/state`` inventory: slot, item (no namespace),
    count and the damage a tool or armour has taken. None when the state has none."""
    stacks = state.get("inventory")
    if not isinstance(stacks, list):
        return None
    out = []
    for stack in stacks:
        if not isinstance(stack, dict) or not isinstance(stack.get("item"), str):
            continue
        entry = {
            "slot": stack.get("slot"),
            "item": stack["item"].removeprefix("minecraft:"),
            "count": stack.get("count", 1),
        }
        if isinstance(stack.get("damage"), int):
            entry["damage"] = stack["damage"]
        out.append(entry)
    return out


def players(server: str, *, client=None) -> dict:
    """Everyone on the server: where each one is, ``alive``, ``mode``, ``health``,
    ``food`` and what they carry. People first, then bots, each by name. ``note``
    says why the list is empty when the server cannot be asked; never an error."""
    out: dict = {"server": known(server), "players": [], "note": None}
    try:
        client = client or client_for(server)
        names = play_runs.bot_names()
        rows = []
        for p in sorted(client.online().values(), key=lambda p: p["name"].lower()):
            if not _PLAYER.fullmatch(p["name"]):
                continue
            row = {
                "name": p["name"],
                "bot": p.get("fake") is True or names.is_bot(p["name"]),
                "position": p.get("position"),
                "dimension": p.get("dimension"),
                "mode": p.get("mode"),
                "alive": p.get("alive", True),
                "health": p.get("health"),
                "food": p.get("food"),
                "inventory": carried(p),
            }
            if row["bot"] and row["health"] is None:
                try:
                    state = client.transport.get(f"/state?body={p['name']}")
                except ArenaError:
                    state = {}
                row["health"] = state.get("health")
                row["food"] = state.get("food")
                row["inventory"] = carried(state)
            rows.append(row)
        out["players"] = sorted(rows, key=lambda r: r["bot"])
    except (ArenaError, OSError, ValueError, KeyError, TypeError, AttributeError) as e:
        out["note"] = _why(server, e)
    return out


def surface(server: str, query: dict[str, str], *, client=None) -> dict:
    """The loaded ground of an area as the bridge's ``/surface`` paints it
    (mcb-body ``SurfaceMap``), under ``ground``; None with a ``note`` when there is no
    picture. A server whose mod is older than the map has no ``/surface``."""
    out: dict = {"server": known(server), "ground": None, "note": None}
    asked = {k: query[k] for k in SURFACE_FIELDS if query.get(k)}
    try:
        client = client or client_for(server)
        out["ground"] = client.transport.get(f"/surface?{urlencode(asked)}")
    except ArenaError as error:
        if error.reason == "http_404":
            out["note"] = (
                f"The {server} server runs an older mod that cannot draw the ground. "
                "Install the current mod and restart it."
            )
        elif error.reason == "http_503":
            out["note"] = f"The {server} server is too busy to draw the ground."
        else:
            out["note"] = _why(server, error)
    except (OSError, ValueError, KeyError, TypeError, AttributeError) as error:
        out["note"] = _why(server, error)
    return out
