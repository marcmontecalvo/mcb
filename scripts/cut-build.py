# ruff: noqa: E501
"""Cuts a box out of a build file, with what is in and on its blocks: one machine of a large schematic.

    uv run --locked python scripts/cut-build.py <file.build.json> X Y Z X2 Y2 Z2 <out.build.json> [--name NAME]

The corners are cells of the drawing, both inside.
"""

import argparse
import base64
import gzip
import json
import struct
from pathlib import Path


def cut(build: dict, low: tuple, high: tuple, name: str) -> dict:
    sx, _, sz = build["size"]
    raw = base64.b64decode(build["blocks"])
    raw = gzip.decompress(raw) if build["schema"] == 2 else raw
    cells = struct.unpack(f"<{len(raw) // 2}H", raw)
    size = [b - a + 1 for a, b in zip(low, high, strict=True)]
    palette, kinds, places = [build["palette"][0]], {0: 0}, {}
    blocks = []
    for y in range(low[1], high[1] + 1):
        for z in range(low[2], high[2] + 1):
            for x in range(low[0], high[0] + 1):
                cell = (y * sz + z) * sx + x
                kind = cells[cell]
                if kind not in kinds:
                    kinds[kind] = len(palette)
                    palette.append(build["palette"][kind])
                places[cell] = len(blocks)
                blocks.append(kinds[kind])
    items, numbers = [], {}

    def item(number: int) -> int:
        if number not in numbers:
            numbers[number] = len(items)
            items.append(build["items"][number])
        return numbers[number]

    def inside(rows: list) -> list:
        out = []
        for row in rows:
            if row["cell"] not in places:
                continue
            row = {**row, "cell": places[row["cell"]]}
            if "slots" in row:
                row["slots"] = [
                    [slot, item(kind), count] for slot, kind, count in row["slots"]
                ]
            if "item" in row:
                row["item"] = item(row["item"])
            if "worn" in row:
                row["worn"] = {slot: item(kind) for slot, kind in row["worn"].items()}
            out.append(row)
        return out

    out = {
        "schema": 2,
        "name": name,
        "source": build["source"],
        "size": size,
        "palette": palette,
    }
    packed = gzip.compress(struct.pack(f"<{len(blocks)}H", *blocks), mtime=0)
    out["blocks"] = base64.b64encode(packed).decode()
    data, entities = inside(build.get("data", [])), inside(build.get("entities", []))
    return {**out, "items": items, "data": data, "entities": entities}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("build", type=Path)
    parser.add_argument("corners", type=int, nargs=6)
    parser.add_argument("out", type=Path)
    parser.add_argument("--name")
    args = parser.parse_args()
    build = json.loads(args.build.read_text("utf-8"))
    part = cut(
        build,
        args.corners[:3],
        args.corners[3:],
        args.name or args.out.name.split(".")[0],
    )
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(
        json.dumps(part, separators=(",", ":"), ensure_ascii=False) + "\n", "utf-8"
    )
    print(f"{args.out}: {part['size']}, {len(part['data'])} cells with contents")


if __name__ == "__main__":
    main()
