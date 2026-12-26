# ruff: noqa: E501
"""What is in a box of a saved world, layer by layer: how deep a hole is and what was left in it.

MCLAB_INSTANCE=<name> uv run --locked python scripts/hole.py X0 Z0 X1 Z1 [--low -64] [--high 200] [--layers 8]
"""

import argparse

from region_blocks import KINDS, Box

from mclab.paths import SERVER


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    for name in ("x0", "z0", "x1", "z1"):
        parser.add_argument(name, type=int)
    parser.add_argument("--low", type=int, default=-64)
    parser.add_argument("--high", type=int, default=200)
    parser.add_argument("--layers", type=int, default=8, help="layers to a line")
    a = parser.parse_args()
    box = Box(SERVER / "world", a.x0, a.z0, a.x1, a.z1, a.low, a.high)
    for start in range(a.low, a.high, a.layers):
        band = dict.fromkeys(KINDS, 0)
        for y in range(start, min(start + a.layers, a.high)):
            for name, n in box.count(y).items():
                band[name] += n
        full = 1 - band["air"] / sum(band.values())
        if full:
            print(
                f"y {start:4}: {full:6.1%}  "
                + ", ".join(f"{k} {v}" for k, v in band.items() if v and k != "air")
            )
    marks = (0, 1, 10, 50, 90, 99, 100)
    print(
        "top by percent of the columns", dict(zip(marks, box.tops(*marks), strict=True))
    )


if __name__ == "__main__":
    main()
