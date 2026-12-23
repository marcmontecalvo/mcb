"""The dashboard's "Design an arena" form: ``/api/arenas/design`` and ``/api/arenas``.

The mod lays the arena out and judges it (``arena_plan`` of the ``custom`` design,
``core.arena.design.CustomArena``); this module only shows the form its choices, which
are generated from the Java, and saves the plan as ``arenas/<name>.json``. With the
arena server down nothing is designed and the answer says so (503).
"""

from __future__ import annotations

import json
from collections.abc import Callable
from pathlib import Path

from mclab.arena.client import ARENAS, UPDATE_MOD, ArenaClient, ArenaError
from mclab.arena_kit_api import Reply, default_client, failure

DESIGN = "custom"  # core.arena.design.Designs.CUSTOM
OPTIONS = ARENAS / "designer" / "options.json"  # gradlew :arena:generateArenaPlans


def options() -> Reply:
    """``GET /api/arenas/design``: palettes, cover styles, limits and defaults."""
    return 200, json.loads(OPTIONS.read_text(encoding="utf-8"))


def create(
    form: dict,
    client_factory: Callable[[], ArenaClient] | None = None,
    root: Path | None = None,
) -> Reply:
    """``POST /api/arenas``: the mod's plan for ``form``, saved as
    ``<root>/<name>.json``; a plan file already there is never overwritten."""
    try:
        answer = (client_factory or default_client)().plan(DESIGN, form)
    except ArenaError as error:
        if error.reason == "unknown_design":
            error = ArenaError(
                "mod_outdated",
                "the arena server's mod cannot design arenas yet: " + UPDATE_MOD,
            )
        return failure(error)
    plan, problems = answer["plan"], answer["problems"]
    if problems:
        return 400, {
            "error": "the arena would not work: " + "; ".join(problems),
            "code": "bad_plan",
        }
    path = (ARENAS if root is None else root) / f"{plan['name']}.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    try:
        with path.open("x", encoding="utf-8", newline="\n") as file:
            file.write(json.dumps(plan, indent=1) + "\n")
    except FileExistsError:
        return 400, {
            "error": f"an arena named {plan['name']!r} already exists",
            "code": "duplicate_name",
        }
    return 200, {
        "name": plan["name"],
        "path": f"arenas/{path.name}",
        "plan": plan,
        "size": plan["size"],
    }
