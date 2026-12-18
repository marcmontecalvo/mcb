"""Checkpoints of a build in progress, to fast-forward a test to a known point.

``snapshot`` records, from a live body, every cell it has seen in an area (by default
the template's cells, air included, so the cells the run cleared are cleared again),
the inventory and the containers it knows the contents of. ``restore`` sets a fresh
copy of the same seed's world up from it with the lab ``kit`` op (64 blocks a call, no
neighbour updates, so order does not matter), chests refilled, after which the mod's
build job carries on from the next phase. The body is not moved: the build walks to
its own stances. Not recorded: gathering results (trees cut, stations) outside the
area.

Stage snapshots: ``site_ready`` (site cleared and level, no house block yet) and
``structure_done`` (the structure in, the details not) cover the whole site box and
the chests, and are published to the stage library
(``results/stages/<build key>/<stage>.json``, newest wins) so a lab can start from
the middle of a build: ``run-build.py --from site_ready``.
"""

from __future__ import annotations

import json
import re
from collections.abc import Callable
from pathlib import Path

from mclab import build_plan as bp

VERSION = 2
VERSIONS = (1, 2)  # 1: template cells and inventory only
KIT_PLACE_MAX = 64  # LabKit.MAX_PLACE
SCAFFOLDING = "minecraft:scaffolding"  # the build's temporary climbing block
STAGES = ("site_ready", "structure_done")  # in build order
# ``until`` names a milestone: the stage it saves.
UNTIL_STAGE = {"site": "site_ready", "structure": "structure_done"}
STAGE_PATTERN = "|".join(STAGES)
UNTIL_PATTERN = "|".join(UNTIL_STAGE)


def is_stage(name) -> bool:
    return name in STAGES


def is_until(name) -> bool:
    return isinstance(name, str) and name in UNTIL_STAGE


def until_stage(until: str) -> str:
    """The stage an ``until`` milestone saves."""
    if not is_until(until):
        raise ValueError(f"unknown milestone {until!r}")
    return UNTIL_STAGE[until]


def stage_rank(stage: str) -> int:
    """Build order of the stages."""
    if not is_stage(stage):
        raise ValueError(f"unknown stage {stage!r}")
    return STAGES.index(stage)


# Below the site's ground: site prep fills ponds and holes from their bed up.
SITE_DEPTH = 8
SITE_ABOVE = 4  # above the template: tree tops cleared over the site
Pos = tuple[int, int, int]
Box = tuple[Pos, Pos]  # inclusive corners


def site_box(
    template: bp.Template,
    margin: int = 1,
    depth: int = SITE_DEPTH,
    above: int = SITE_ABOVE,
) -> Box:
    """The cells a stage snapshot keeps: the site prep area (footprint plus
    ``margin``), from ``depth`` under the ground to ``above`` over the template."""
    site = bp.site_area(template, margin)
    return (
        (site.x0, site.ground_y - depth, site.z0),
        (site.x1, site.top_y + above, site.z1),
    )


def save(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(data, indent=1), encoding="utf-8")
    tmp.replace(path)  # a reader never sees half a stage


def load(path: Path) -> dict:
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    if data.get("version") not in VERSIONS:
        raise ValueError(f"unsupported checkpoint version: {data.get('version')}")
    return data


def stage_path(build_key: str, stage: str, root: Path) -> Path:
    """The stage library file of a build key (``run_digest.build_key``)."""
    if not is_stage(stage):
        raise ValueError(f"unknown stage {stage!r}; one of {STAGES}")
    return root / re.sub(r"[^A-Za-z0-9@,#._+-]", "_", build_key) / f"{stage}.json"


def find_stage(build_key: str, stage: str, root: Path) -> Path:
    """The library's ``stage`` of a build key; FileNotFoundError says what is there
    and how to make the missing one."""
    path = stage_path(build_key, stage, root)
    if path.is_file():
        return path
    held = sorted(p.stem for p in path.parent.glob("*.json")) or ["nothing"]
    until = next(u for u, s in UNTIL_STAGE.items() if s == stage)
    raise FileNotFoundError(
        f"no {stage} stage for {build_key} (the library holds {', '.join(held)}); "
        f"a run with --until {until} saves one"
    )


def check_build(data: dict, build_sha256: str) -> None:
    """Refuse a stage taken with another version of the build file: its cells
    would not be that template's."""
    taken = data.get("build_sha256")
    if taken and taken != build_sha256:
        raise ValueError(
            f"the {data.get('stage', 'checkpoint')} stage was taken with another "
            "version of the build file; make it again"
        )


def chests_of(data: dict) -> list[list[int]]:
    """The container positions a snapshot holds the contents of."""
    return [list(c["pos"]) for c in data.get("containers") or ()]


def furnaces_of(data: dict) -> list[list[int]]:
    """The crew's furnaces when the stage was taken (none for a stage saved before
    the list). Their contents are not kept: the job that resumes finds them empty."""
    return [list(c) for c in data.get("furnaces") or ()]


def scaffolds_of(data: dict) -> set[Pos]:
    """The build's own scaffolding standing when the stage was taken. A stage saved
    before the list: every scaffolding cell it holds (nothing else puts scaffolding
    in the site box)."""
    if "scaffolds" in data:
        return {tuple(p) for p in data["scaffolds"]}
    return {
        (x, y, z)
        for x, y, z, state in data.get("cells") or ()
        if bp.parse_state(state)[0] == SCAFFOLDING
    }


def _stacks(contents: dict[str, int], stack: Callable[[str], int]) -> list[dict]:
    out = []
    for item, n in contents.items():
        size = max(1, stack(item))
        while n > 0:
            out.append({"item": item, "count": min(n, size)})
            n -= size
    return out


def restore(
    data: dict,
    feet: Pos,
    kit: Callable[..., dict],
    stack: Callable[[str], int] = lambda item: 64,
) -> int:
    """Put the checkpoint's cells, chest contents and inventory into the world the body
    stands in. ``kit(**fields)`` is the lab kit call; ``feet`` the body's feet cell;
    ``stack(item)`` an item's stack size. Returns the number of cells set."""
    own = {feet, (feet[0], feet[1] + 1, feet[2])}  # the kit refuses the body's cells
    filled = {tuple(c["pos"]): c["contents"] for c in data.get("containers") or ()}
    places = []
    for x, y, z, state in data["cells"]:
        if (x, y, z) in own:
            continue
        place = {"state": state, "offset": [x - feet[0], y - feet[1], z - feet[2]]}
        if (x, y, z) in filled:
            place["contents"] = _stacks(filled[(x, y, z)], stack)
        places.append(place)
    stacks = [{"item": i, "count": n} for i, n in data["inventory"].items()]
    kit(inventory=stacks)
    for i in range(0, len(places), KIT_PLACE_MAX):
        kit(place=places[i : i + KIT_PLACE_MAX])
    return len(places)
