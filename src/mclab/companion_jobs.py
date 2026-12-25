"""What each companion job intent asks of the mod, how it is told while it runs and how
its end reads (``Session.prepare`` builds a ``JobSpec``; the host starts it as one Java
job and watches ``GET /jobs``).

The mod plans, queues and runs the job; here is only the wire payload of an intent, the
progress words of a job's state and the sentence a failed end gets. A gather's
restocking for a build, the walk to a player out of sight and a body that dies mid-job
are all the mod's.
"""

from __future__ import annotations

import json
import math
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path

from mclab import special_items
from mclab.companion_body import BodyDied
from mclab.companion_intents import MAX_COUNT

BUILD_OFFSET = (3, 0, 2)  # default build origin from the feet (dashboard dx/dz)
WAIT_CELLS = 3  # cells named in a line about a wait; the rest is counted
LASTS = "survives_restart"  # a request whose job goes on after a server restart


class JobFailed(Exception):
    """A job ended without reaching its goal; the message is for a player or model.
    ``result`` is what it had done by then (None: its kind doesn't say)."""

    result: dict | None = None


@dataclass(frozen=True)
class JobSpec:
    """One intent as a Java job. ``telling(state)`` is the job's state as progress
    fields; ``result(state, why, feet)`` is what a job that ended gives: the intent's
    result (``why`` None: it reached its aim) or a ``JobFailed`` saying why not.
    ``feet`` is the body's feet cell (None: unknown). ``spent(state)`` is what a job
    that ended short of its aim had done (None: its kind doesn't say). ``notice`` is
    said in the game's chat when the job starts."""

    kind: str
    payload: dict
    telling: Callable[[dict], dict]
    result: Callable[[dict, str | None, tuple | None], dict]
    spent: Callable[[dict], dict] | None = None
    notice: str | None = None

    @property
    def lasts(self) -> bool:
        """The mod goes on with the job after a restart of the server."""
        return self.payload.get(LASTS) is True


def _short(item: str) -> str:
    """An id as words: ``minecraft:oak_log`` -> oak log, ``#minecraft:logs`` -> logs."""
    return item.removeprefix("#").removeprefix("minecraft:").replace("_", " ")


def _total(counts: dict | None) -> int:
    return sum((counts or {}).values())


def where(position) -> str:
    """A position as the cells it stands in: ``10 64 -3``."""
    return " ".join(str(int(math.floor(v))) for v in position)


def feet_cell(position) -> tuple[int, int, int]:
    """The integer feet cell, as ``CompanionBody.position`` names the body's own
    (a player on a slab top stands in the slab's cell)."""
    x, y, z = position
    return (math.floor(x), math.floor(y + 1e-6), math.floor(z))


def is_device(name: str) -> bool:
    """A redstone device the mod has a drawing of (docs/REDSTONE.md)."""
    return name in devices()


# Kinds of machine that the answer to a build names.
MACHINES = 12


def devices() -> list[str]:
    return sorted(path.stem for path in device_folder().glob("*.json"))


def device_folder() -> Path:
    from mclab import paths

    return paths.ROOT / "mcb-core/redstone/src/main/resources/mcb/devices"


def template_path(name: str):
    """``builds/<name>.build.json`` (or a test schematic), resolved as the dashboard
    resolves its build list."""
    from mclab import paths
    from mclab.dashboard_runs import SCHEMATIC_DIRS, companion_file, companion_files

    stem = name.removesuffix(".build.json")
    for directory in SCHEMATIC_DIRS:
        relative = f"{directory}/{stem}.build.json"
        if (paths.ROOT / relative).is_file():
            return companion_file(relative, ".build.json", SCHEMATIC_DIRS, "template")
    known = [
        Path(p).name.removesuffix(".build.json")
        for p in companion_files(".build.json", SCHEMATIC_DIRS)
    ]
    raise JobFailed(
        f"No build template called {stem!r}; known: {', '.join(known) or 'none'}; "
        f"redstone devices: {', '.join(devices())}"
    )


def why_ended(kind: str, status: str, state: dict) -> str | None:
    """Why a job that left RUNNING did not reach its aim (None: it did). The first of
    the state's ``reason``, ``stop`` and ``error``, else the status. A body that left
    its job is a death."""
    if status == "DONE":
        return None
    ended = (state.get(key) for key in ("reason", "stop", "error"))
    why = next(filter(None, ended), status.lower())
    if why == "no_bodies":
        raise BodyDied(f"the body left its {kind}")
    return why


# --- goto and follow ----------------------------------------------------------------


def _hint(player: str | None, actor) -> dict:
    """Where a player out of sight is looked for first: where they asked from."""
    position = getattr(actor, "position", None)
    if player is None or position is None:
        return {}
    asked = (actor.name or "").lower() == player.lower()
    return {"hint": list(feet_cell(position))} if asked else {}


def _walk_result(aim: str, player: str | None, state: dict, why, feet):
    """How a walking job that did not arrive says so."""
    if why == "not_seen":
        raise JobFailed(f"I can't see {player}")
    if why == "unknown_place":
        raise JobFailed(state["detail"])
    here = where(feet) if feet else "an unknown place"
    if why == "target_left_dimension":
        there = _short(state.get("target_dimension") or "another dimension")
        raise JobFailed(f"{player} went to {there}; I am at {here}")
    raise JobFailed(f"I could not {aim}; I stopped at {here} ({why})")


def _aimed(target: dict) -> tuple[dict, str]:
    """A walk's target as the job reads it, and what to call it."""
    if "player" in target:
        return {"player": target["player"]}, target["player"]
    if "place" in target:  # the job looks it up in the body's places
        return {"place": target["place"]}, target["place"]
    return {"pos": list(target["pos"])}, where(target["pos"])


def goto(args: dict, actor) -> JobSpec:
    player = args["target"].get("player")
    to, label = _aimed(args["target"])

    def telling(state):
        gap = state.get("gap")
        left = "" if gap is None else f", {gap:.0f} blocks to go"
        return {"stage": "walking", "detail": f"to {label}{left}"}

    def result(state, why, feet):
        if why is not None:
            _walk_result(f"get to {label}", player, state, why, feet)
        return {"arrived": label, "position": list(feet) if feet else None}

    payload = {"target": to, "radius": args["radius"], **_hint(player, actor)}
    return JobSpec("goto", payload, telling, result)


def follow(args: dict, actor) -> JobSpec:
    """Keep within ``distance`` of the player until stopped (never ends by itself).
    Out of sight, the bot goes where they were last seen and waits."""
    player = args["player"]
    payload = {"player": player, "distance": args["distance"], **_hint(player, actor)}
    return _escort("follow", payload, player, player)


def guard(args: dict, actor) -> JobSpec:
    """A follow of the player, or a post kept, whose ward the bot's self-defence
    fights for too."""
    player = args["target"].get("player")
    to, label = _aimed(args["target"])
    payload = {"target": to, "distance": args["distance"], **_hint(player, actor)}
    return _escort("guard", payload, label, player)


def _escort(kind: str, payload: dict, label: str, player: str | None) -> JobSpec:
    def result(state, why, feet):
        if why is not None:
            _walk_result(f"{kind} {label}", player, state, why, feet)
        return state

    return JobSpec(
        kind,
        payload,
        lambda state: {"stage": state.get("stage"), "detail": state.get("detail")},
        result,
    )


# --- attack -------------------------------------------------------------------------


def attack(args: dict, actor) -> JobSpec:
    """The owner's order, run by the attack job in the mod: it finds the target, closes
    in and fights it, and the guard stands down for an arena match. ``target``:
    ``{"mob": id}``, ``{"player": name}``, ``{"arena": name | True}``, or
    ``{"nearest_hostile": True}``, which the mod takes as an empty target."""
    target = args["target"]
    payload = {"target": {} if target.get("nearest_hostile") else target}
    if args.get("weapon"):
        payload["weapon"] = args["weapon"]
    if args.get("boss") is True:
        payload["boss"] = True

    return JobSpec("attack", payload, _staged, _tallied, _tally)


def _staged(state: dict) -> dict:
    told = {"stage": state.get("stage"), "detail": state.get("detail")}
    if state.get("waves") is not None:
        told["done"] = state.get("waves_cleared")
        told["total"] = state.get("waves")
    return told


def _tallied(state: dict, why, feet) -> dict:
    if why is not None:
        raise JobFailed(state.get("detail") or why)
    return _tally(state)


def _tally(state: dict) -> dict:
    """An attack's counts (kills, shots, damage, ...) without its progress fields."""
    return {
        key: value
        for key, value in state.items()
        if key not in ("stage", "detail", "reason")
    }


def started_by_the_mod(kind: str) -> JobSpec:
    """A job the mod gave the body itself (an arena series' attack, a build it goes on
    with after a restart): it is read, never sent."""
    if kind == "build":
        return JobSpec(kind, {LASTS: True}, _building, _built(None, None))
    return JobSpec(kind, {}, _staged, _tallied, _tally)


# --- gather -------------------------------------------------------------------------


def gather(args: dict, actor) -> JobSpec:
    item, count = args["item"], args["count"]
    had: list[int] = []  # what the body held when the job was first seen

    def telling(state):
        have = _total(state.get("have"))
        if not had:
            had.append(have)
        return {
            "stage": state.get("phase"),
            "done": have,
            "total": count,
            "detail": f"{len(state.get('plan') or ())} tasks",
        }

    def result(state, why, feet):
        held = _total(state.get("have"))
        if why is None:
            tasks = len(state.get("plan") or ())
            return {
                "item": item,
                "held": held,
                "gathered": held - had[0],
                "tasks": tasks,
            }
        reasons = [row["reason"] for row in state.get("missing") or ()]
        reason = f": {', '.join(dict.fromkeys(reasons))}" if reasons else ""
        raise JobFailed(
            f"I have {held}/{count} {_short(item)}; gathering stopped ({why}{reason})"
        )

    return JobSpec("gather", {"want": {item: count}}, telling, result)


# --- build --------------------------------------------------------------------------


def _waiting(waits) -> str:
    """What a build waits on (other jobs' cells its only way crosses), as one line:
    each job once, with the cells it holds in the way. Empty when there are none."""
    on: dict[str, set[str]] = {}
    for wait in waits or ():
        on.setdefault(wait["on"], set()).update(wait["cells"])
    parts = []
    for job, cells in on.items():
        named = sorted(cells, key=lambda c: tuple(int(v) for v in c.split(",")))
        more = len(named) - WAIT_CELLS
        text = " ".join(named[:WAIT_CELLS]) + (f" and {more} more" if more > 0 else "")
        parts.append(f"job {job} for {text}")
    return f"on {'; '.join(parts)}" if parts else ""


def _building(state: dict) -> dict:
    """A Java build's state as progress fields. While it is ``held`` (nobody works
    and a wait on other jobs' cells is held), its stage is ``waiting`` (a quiet
    stage, not a stall) and the detail names them; otherwise the detail is "" so
    the host clears it."""
    detail = _waiting(state.get("waits")) if state.get("held") else ""
    return {
        "stage": "waiting" if detail else state.get("phase"),
        "done": state.get("done"),
        "total": state.get("total"),
        "detail": detail,
    }


def _in_the_way(name: str, rows: list[dict]) -> str:
    """The end of a build whose site holds something it must not touch."""
    named = [
        f"{_short(row['block'])} at {row['cell'].replace(',', ' ')}"
        for row in rows[:WAIT_CELLS]
    ]
    more = f" and {len(rows) - WAIT_CELLS} more" if len(rows) > WAIT_CELLS else ""
    return (
        f"I did not build the {name}: its area overlaps something I must not touch "
        f"({', '.join(named)}{more})"
    )


def _machines(purposes: list[dict]) -> list[str]:
    """What the machines of a build are for, alike ones together, the rarest first."""
    told: dict[str, int] = {}
    for row in purposes:
        said = f"{row['is']}: {row['what']}"
        told[said] = told.get(said, 0) + 1
    rows = sorted(told.items(), key=lambda row: row[1])[:MACHINES]
    return [said if n == 1 else f"{n} x {said}" for said, n in rows]


def _built(name: str | None, origin: list[int] | None):
    """How a build says it ended. One gone on with after a restart was asked for by an
    earlier host: which template it is, and where, is not known (None)."""

    def result(state, why, feet):
        if why is None:
            done = {} if name is None else {"template": name, "origin": origin}
            done["placed"] = state.get("done", 0)
            if "works" in state:  # a redstone device, which the bot tried
                done["works"] = state["works"]
                done["untried"] = state.get("untried") or []
            seen = state.get("circuits") or {}
            if seen.get("machines"):  # the redstone beside its drawing
                done["redstone"] = {
                    key: seen[key]
                    for key in ("machines", "as_drawn", "run", "differ", "unseen")
                }
                if seen["differ"]:
                    done["redstone_differs_at"] = [m["at"] for m in seen["differing"]]
            if state.get("purposes"):
                done["machines"] = _machines(state["purposes"])
            left = special_items.missing(state)
            if left:
                done["left_for_you"] = special_items.listed(left)
                done["special_left"] = state["special_left"]
            return done
        blocked = state.get("site_blocked") or []
        if blocked and all(row["reason"] == "protected" for row in blocked):
            raise JobFailed(_in_the_way(name or "house", blocked))
        short = state.get("shortfall") or {}
        lacks = ", ".join(f"{n} {_short(i)}" for i, n in sorted(short.items()))
        raise JobFailed(
            f"The {name + ' ' if name else ''}build stopped: {why}"
            + (f" (short of {lacks})" if lacks else "")
        )

    return result


def build(args: dict, feet) -> JobSpec:
    """One Java build job: it restocks what it is short of itself (a gather on its
    builder's body) and ends ``blocked`` only when that brings nothing. ``feet``: the
    body's feet cell, where the default origin is taken from (None: unknown)."""
    name, origin = args["template"], args["origin"]
    if is_device(name):  # the mod has the drawing itself
        what, special = {"device": name, "try": True}, None
    else:
        schematic = json.loads(template_path(name).read_text(encoding="utf-8"))
        what = {"template": schematic, "try": True}
        special = special_items.needed(schematic)
    if origin is None:
        if feet is None:
            raise JobFailed("I don't know where I am, so no origin for the build")
        origin = tuple(a + b for a, b in zip(feet, BUILD_OFFSET, strict=True))
    origin = [int(v) for v in origin]

    payload = {
        **what,
        "origin": origin,
        "rotation": args["rotation"],
        LASTS: True,
    }
    notice = special and (
        f"The {name} needs items I can't make: {special_items.listed(special)}. "
        "Put them in a chest here or add them later; I build the rest"
    )
    told = _built(name, origin)
    return JobSpec("build", payload, _building, told, notice=notice or None)


def device(args: dict, actor) -> JobSpec:
    """Runs a device that stands: its switch, its input or its chests."""
    payload = {"device": args["device"], "do": args["do"]}
    if args["item"]:
        item = f"minecraft:{_short(args['item'])}"
        payload["items"] = {item: args["count"] or MAX_COUNT}
    if args["into"]:
        payload["into"] = list(args["into"])

    def result(state, why, feet):
        if why is not None:
            raise JobFailed(state.get("detail") or why)
        told = ("device", "do", "detail", "origin", "moved", "left")
        return {key: state.get(key) for key in told}

    return JobSpec("run_device", payload, _staged, result)


def prepare(intent: str, args: dict, actor, feet) -> JobSpec:
    """The job spec of a job intent."""
    if intent == "build":
        return build(args, feet)
    maker = {
        "goto": goto,
        "follow": follow,
        "guard": guard,
        "gather": gather,
        "device": device,
        "attack": attack,
    }.get(intent)
    if maker is None:
        raise JobFailed(f"{intent} is not a job")
    return maker(args, actor)
