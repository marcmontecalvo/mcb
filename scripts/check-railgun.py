# ruff: noqa: E501
"""Live check: fires a railgun that stands on one's own server, at walls and at nothing, and says where the slugs came down.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/check-railgun.py --origin X Y Z [--walls 100 250 400] [--shots 3]

``--origin`` is where ``check-redstone.py --only railgun`` built it (unturned: it shoots east). For each distance a bot builds a wall across
the line of fire and another uses the button; the holes tell how straight it flew. Without a wall the crater tells how far it flies until it goes off.
The server has to tick that far from the gun: ``simulation-distance=32``, which is 512 blocks. The last wall stays, and so does a ``--target``.
"""

import argparse
import base64
import json
import struct
import sys
import time
import uuid
from pathlib import Path

from live_common import finish, kit, record_crash, results_folder

from mclab import jobs_client
from mclab.bridge import Bridge
from mclab.paths import INSTANCE, LAB_INSTANCE, ROOT

DRAWING = ROOT / "mcb-core/redstone/src/main/resources/mcb/devices/railgun.json"
WIDE, HIGH, THICK = 11, 9, 2
STONE = "minecraft:white_concrete"
FLIES_S = 8  # from the button until the slug has gone off
AIR = {"minecraft:air", "minecraft:cave_air"}


def redstone():
    """``check-redstone.py`` runs one job and waits for it."""
    import importlib.util

    path = Path(__file__).with_name("check-redstone.py")
    spec = importlib.util.spec_from_file_location("check_redstone", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def plan(name: str, palette: list, size: list, marks: list) -> dict:
    return {
        "schema": 1,
        "name": name,
        "source": "check-railgun",
        "size": size,
        "palette": palette,
        "blocks": base64.b64encode(struct.pack(f"<{len(marks)}H", *marks)).decode(),
        "items": [],
        "data": [],
    }


def wall() -> dict:
    size = [THICK, HIGH, WIDE]
    return plan("wall", ["minecraft:air", STONE], size, [1] * (WIDE * HIGH * THICK))


def rings(middle: int) -> dict:
    """A target: rings of red and white round the cell at the height ``middle``, as wide as a wall and as high."""
    marks = [
        1 + max(abs(y - middle), abs(z - WIDE // 2)) % 2
        for y in range(HIGH)
        for z in range(WIDE)
    ]
    palette = ["minecraft:air", "minecraft:red_concrete", STONE]
    return plan("target", palette, [1, HIGH, WIDE], marks)


def stands(bridge, low, high) -> dict:
    out = {}
    for box in jobs_client.dump_boxes([low, high]):
        dump = jobs_client.region_dump(bridge, box)
        out.update({tuple(c[:3]): c[3] for c in dump["cells"]})
    return {c: s for c, s in out.items() if s not in AIR}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.partition("\n")[0])
    parser.add_argument("--origin", type=int, nargs=3, required=True)
    parser.add_argument("--walls", type=int, nargs="*", default=[100, 250, 400])
    parser.add_argument("--shots", type=int, default=3)
    parser.add_argument(
        "--target", type=int, help="leave a target there, for others to shoot at"
    )
    parser.add_argument("--free", type=int, default=0, help="shots at nothing")
    args = parser.parse_args()
    if INSTANCE.name == LAB_INSTANCE:
        print("It blows holes: set MCLAB_INSTANCE to a server of your own")
        return 2
    base = redstone()
    live = base.live_build()
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    rows: list[dict] = []

    def record(case, ok, detail):
        rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})
        print(f"{'PASS' if ok else 'FAIL'}  {case}  {detail}", flush=True)

    x, y, z = args.origin
    parts = json.loads(DRAWING.read_text("utf-8"))["parts"]
    muzzle = [a + b for a, b in zip(args.origin, parts["muzzle"], strict=True)]
    size = json.loads(DRAWING.read_text("utf-8"))["layers"]
    gun = (
        args.origin,
        [x + len(size[0][0]) - 1, y + len(size) - 1, z + len(size[0]) - 1],
    )
    tag = uuid.uuid4().hex[:5]
    gunner = live.Bot(folder, f"G_{tag}", [x - 3, y, z + 14])
    builder = live.Bot(folder, f"W_{tag}", [x + 60, y, z + 30])

    def fire(n: int) -> None:
        shot = base.run_job(
            gunner, "run_device", device="railgun", do="on", origin=args.origin
        )
        if shot["status"] != "DONE":
            raise RuntimeError(f"shot {n}: {shot['state']}")
        until = time.monotonic() + FLIES_S
        while time.monotonic() < until:
            gunner.beat()
            builder.beat()
            time.sleep(0.25)

    try:
        live.start_server()
        lab = Bridge(folder / "events-lab.sqlite3")
        lab.budget = None
        lab.synchronize()
        for b in (gunner, builder):
            b.enter(first=True)
            kit(lab, player=b.name, gamemode="creative")
        lab.close()
        before = stands(gunner.bridge, *gun)
        record(
            "the gun is loaded and stands", len(before) > 1000, f"{len(before)} blocks"
        )
        if args.free:
            low = [muzzle[0] + 1, y - 1, muzzle[2] - 12]
            high = [muzzle[0] + 480, y - 1, muzzle[2] + 12]
            ground = {
                (a, y - 1, c)
                for a in range(low[0], high[0] + 1)
                for c in range(low[2], high[2] + 1)
            }

            def holes() -> set:
                return ground - set(stands(gunner.bridge, low, high))

            for n in range(args.free):
                was = holes()
                fire(n)
                gone = holes()
                # the farthest crater; one shot goes off where the last did
                end = max((c[0] for c in gone), default=0)
                last = [c for c in gone if c[0] > end - 14]
                ahead, aside = (
                    sum(c[i] for c in last) / max(1, len(last)) - muzzle[i]
                    for i in (0, 2)
                )
                record(
                    f"at nothing, shot {n + 1}",
                    bool(gone),
                    f"crater {ahead:.0f} ahead of the muzzle, {aside:+.1f} to the side, {len(gone - was)} blocks of it new",
                )
        for far in args.walls:
            corner = [muzzle[0] + far, y, muzzle[2] - WIDE // 2]
            opposite = [corner[0] + THICK - 1, y + HIGH - 1, corner[2] + WIDE - 1]
            for n in range(args.shots):
                built = base.run_job(
                    builder, "creative_build", template=wall(), origin=corner, margin=0
                )
                whole = stands(builder.bridge, corner, opposite)
                if built["status"] != "DONE" or len(whole) != WIDE * HIGH * THICK:
                    raise RuntimeError(f"no wall: {built['state']}")
                fire(n)
                left = stands(builder.bridge, corner, opposite)
                hole = [c for c in whole if c not in left and c[0] == corner[0]]
                at = [
                    round(sum(c[i] for c in hole) / max(1, len(hole)), 1)
                    for i in (1, 2)
                ]
                record(
                    f"wall at {far}, shot {n + 1}",
                    bool(hole),
                    f"{len(whole) - len(left)} blocks gone, middle {at[1] - muzzle[2]:+.1f} to the side and {at[0] - y:.1f} up"
                    if hole
                    else "no hole",
                )
        if args.target:
            corner = [muzzle[0] + args.target, y, muzzle[2] - WIDE // 2]
            built = base.run_job(
                builder,
                "creative_build",
                template=rings(muzzle[1] - y),
                origin=corner,
                margin=0,
            )
            record(f"target at {args.target}", built["status"] == "DONE", corner)
        after = stands(gunner.bridge, *gun)
        same = {c: s.partition("[")[0] for c, s in before.items()} == {
            c: s.partition("[")[0] for c, s in after.items()
        }
        record("the gun is as it was", same, f"{len(after)} blocks")
    except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
        record_crash(folder, rows, error)
    finally:
        for b in (gunner, builder):
            b.leave()
    return finish(folder, rows, "check-railgun")


if __name__ == "__main__":
    sys.exit(main())
