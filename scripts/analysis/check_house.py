"""Compare every cell of a finished build run with its template, states included.

Usage: check_house.py <run folder>
"""

import json
import sys
from collections import Counter
from pathlib import Path

from mclab import build_plan

ROOT = Path(__file__).resolve().parents[2]


def differences(final: dict) -> tuple[list[tuple], int]:
    """(cell, wanted, found) for each cell that is not exactly as the template has it,
    and how many cells the template has. An absent cell is air."""
    build = json.loads((ROOT / final["build"]).read_text(encoding="utf-8"))
    template = build_plan.Template.from_build(
        build, tuple(final["origin"]), final["rotation"]
    )
    world = {(x, y, z): state for x, y, z, state in final["cells"]}
    rows = [
        (cell, want, world.get(cell, "minecraft:air"))
        for cell, want in template.cells.items()
        if world.get(cell, "minecraft:air") != want
    ]
    return rows, len(template.cells)


def main():
    run = Path(sys.argv[1])
    final = json.loads((run / "checkpoints" / "final.json").read_text(encoding="utf-8"))
    rows, total = differences(final)
    print(f"{total - len(rows)} of {total} cells exactly right")
    print(Counter((want, found) for _, want, found in rows).most_common(20))
    for cell, want, found in rows[:20]:
        print(cell, want, "->", found)


if __name__ == "__main__":
    main()
