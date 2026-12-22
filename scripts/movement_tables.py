"""Write docs/MOVEMENT_MEASUREMENTS.md from the live recordings in tests/data/moves."""

from __future__ import annotations

import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TICKS_PER_SECOND = 20
STILL = 0.001  # blocks per tick: the body has stopped
NEAR_TOP = 0.9  # acceleration is counted to this share of the top speed

# First match wins, so the longer and more particular prefixes come first.
GROUPS = (
    ("Chained moves", ("chain-",)),
    ("Elytra and rockets", ("glide-", "rocket-")),
    ("Riptide", ("riptide-",)),
    ("Wind charges, pearls, TNT and hits", ("windcharge-", "pearl-", "tnt-", "hit-")),
    ("Spear lunge and mace smash", ("lunge-", "mace-")),
    (
        "Water and lava",
        ("water-", "flowing-", "bubble-", "lava-", "depth-strider-", "dolphins-"),
    ),
    ("Falls", ("fall-", "cliff-", "walk-off-", "windcharge-fall-")),
    (
        "Ladders, vines and scaffolding",
        ("ladder-", "vine-", "scaffolding-", "trapdoor-"),
    ),
    (
        "Slowing and special blocks",
        (
            "ice-",
            "packed-ice-",
            "blue-ice-",
            "honey-",
            "slime-",
            "soul-",
            "sand-",
            "mud-",
            "cobweb-",
            "berry-",
            "powder-",
            "snow-layers-",
            "carpet-",
            "slab-",
            "stair-",
        ),
    ),
    (
        "Effects and enchantments",
        (
            "speed-",
            "slowness-",
            "jump-boost-",
            "slow-falling",
            "levitation-",
            "blindness-",
            "haste-",
            "mining-fatigue-",
            "nausea-",
            "swift-sneak-",
        ),
    ),
    (
        "On foot",
        (
            "walk",
            "sprint",
            "sneak",
            "back",
            "jump",
            "stand-jump",
            "turn",
            "strafe-",
            "diagonal-",
            "crawl",
            "step-up-",
            "head-bump",
            "use-",
        ),
    ),
)

COLUMNS = (
    ("ticks", "Ticks"),
    ("distance", "Distance"),
    ("top_speed", "Top speed"),
    ("to_top", "Ticks to 90%"),
    ("stop_ticks", "Ticks to stop"),
    ("coast", "Coast"),
    ("rise", "Rise"),
    ("drop", "Drop"),
    ("damage", "Damage"),
)


INTRO = """\
Written by `scripts/movement_tables.py` from the live recordings in
`tests/data/moves`; do not edit by hand. The simulator reproduces every tick of
every recording exactly (`MoveReplayTest`).

Distance and coast are horizontal blocks. Top speed is horizontal blocks per
second. Ticks to 90% counts from the first movement key to 90% of that top speed.
Ticks to stop and coast are measured after the last movement key, and are blank
when the recording ends before the body stops. Rise and drop are blocks above and
below the start. Damage is health points lost, blank where the recording did not
note health. There are 20 ticks in a second."""


def group(name: str) -> str | None:
    """The table a recording belongs in."""
    return next(
        (heading for heading, prefixes in GROUPS if name.startswith(prefixes)), None
    )


def measure(path: Path) -> dict:
    """Distance, speed, acceleration, stopping, height and health figures."""
    header, *ticks = (
        json.loads(line) for line in Path(path).read_text(encoding="utf-8").splitlines()
    )
    start = header["start"]
    seen = [tick["seen"] for tick in ticks]
    steps = [
        math.hypot(now["x"] - before["x"], now["z"] - before["z"])
        for before, now in zip([start, *seen], seen, strict=False)
    ]
    keyed = [
        index
        for index, tick in enumerate(ticks)
        if tick["held"].get("forward") or tick["held"].get("strafe")
    ]
    top = max(steps)
    to_top = stop_ticks = coast = None
    if keyed and top >= STILL:
        reached = next(
            (i for i in range(keyed[0], len(steps)) if steps[i] >= NEAR_TOP * top), None
        )
        if reached is not None:
            to_top = reached - keyed[0]
        released = keyed[-1] + 1
        stopped = next(
            (i for i in range(released, len(steps)) if steps[i] < STILL), None
        )
        if stopped is not None:
            stop_ticks = stopped - released
            coast = round(sum(steps[released:stopped]), 2)
    heights = [start["y"], *(now["y"] for now in seen)]
    health = [now.get("health") for now in seen]  # the first recordings did not note it
    return {
        "ticks": len(ticks),
        "distance": round(sum(steps), 2),
        "top_speed": round(top * TICKS_PER_SECOND, 2),
        "to_top": to_top,
        "stop_ticks": stop_ticks,
        "coast": coast,
        "rise": round(max(heights) - start["y"], 2),
        "drop": round(start["y"] - min(heights), 2),
        "damage": None if None in health else round(health[0] - min(health), 2),
    }


def render(folder: Path) -> str:
    """The whole document for the recordings in `folder`."""
    paths = sorted(Path(folder).glob("*.jsonl"), key=lambda path: path.stem)
    lines = [
        "# Movement measurements",
        "",
        *INTRO.splitlines(),
    ]
    for heading, _ in GROUPS:
        members = [path for path in paths if group(path.stem) == heading]
        if not members:
            continue
        lines += ["", f"## {heading}", ""]
        lines.append(
            "| Recording | " + " | ".join(title for _, title in COLUMNS) + " |"
        )
        lines.append("|---|" + "---:|" * len(COLUMNS))
        for path in members:
            row = measure(path)
            cells = ("" if row[key] is None else str(row[key]) for key, _ in COLUMNS)
            lines.append(f"| {path.stem} | " + " | ".join(cells) + " |")
    return "\n".join(lines) + "\n"


def main() -> None:
    target = ROOT / "docs/MOVEMENT_MEASUREMENTS.md"
    target.write_text(render(ROOT / "tests/data/moves"), encoding="utf-8", newline="\n")
    print(target)


if __name__ == "__main__":
    main()
