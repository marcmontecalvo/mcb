# ruff: noqa: E501
"""Live check: a companion told to gather coal for the base (order desk, gather job, crew memory).

The base has one chest and it is full. The companion mines a vein from where it also sees a second one, walks home, and is
told to gather twelve coal and store them. It has to go to the second vein, which cannot be seen from home, without
exploring, find the chest full, make another that stands beside it and put the coal in there. A second order must go to the
new chest at once.
"""

import math
import sys
import time
import uuid

from live_common import (
    at,
    feet_cell,
    finish,
    kit,
    open_bridge,
    record_crash,
    results_folder,
    spawn_ready,
)  # fmt: skip

from mclab import jobs_client
from mclab.bridge import Bridge
from mclab.companion_intents import Actor
from mclab.companion_orders import order_line
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

RUN = uuid.uuid4().hex[:6]
NAME = f"Ann{RUN}"
M = "minecraft:"
CHEST, COAL, ORE, AXE = M + "chest", M + "coal", M + "coal_ore", M + "stone_axe"
FULL = (3, 0, -3)  # the base's only chest, from the lab body's feet
NEAR_VEIN, FAR_VEIN = 40, 62  # east of the base; from home neither is within 32 blocks
LOOKOUT = 34  # from here both are
VEIN = [(x, y, z) for x in range(4) for y in range(2) for z in range(2)]
# No tree grows in the lab: the wood for spare tools and a chest comes along.
TOOLS = [
    {"item": M + "stone_pickaxe", "count": 2},
    {"item": M + "oak_log", "count": 32},
    {"item": M + "crafting_table", "count": 1},
    {"item": M + "cooked_beef", "count": 16},
]
CLEAR = [20, 8, 20]
GROUND = (72, 36, 0)  # the middles of the cleared pieces, east of the base


class Check:
    def __init__(self, folder):
        self.folder, self.rows = folder, []
        self.order = order_line()
        self.lab = self.bot = None

    def record(self, case, ok, detail=""):
        print(f"RESULT {case} {'PASS' if ok else 'FAIL'} {detail}", flush=True)
        self.rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})

    def vein(self, east):
        place = [{"offset": list(c), "state": ORE} for c in VEIN]
        kit(self.lab, at=at(self.base, east, 0, 0), place=place)

    def open(self):
        self.lab = open_bridge(self.folder)
        self.lab.budget = None
        self.base = feet_cell(spawn_ready(self.lab))
        # The lab is a slab in the void: ground all the way to the far vein, or its coal falls out of the world.
        for east in GROUND:
            kit(self.lab, at=at(self.base, east, 0, 0), clear=CLEAR)
        kit(self.lab, at=self.base, home=True)
        chest = {
            "offset": list(FULL),
            "state": CHEST + "[facing=south]",
            "contents": [{"item": AXE, "count": 1}] * 27,
        }
        kit(self.lab, at=self.base, place=[chest])
        self.vein(NEAR_VEIN)
        self.vein(FAR_VEIN)
        self.bot = Bridge(self.folder / f"events-{NAME}.sqlite3")
        self.bot.budget = None
        self.bot.synchronize()
        self.bot.lab, self.bot.scoped = False, True
        self.bot.send(
            "spawn",
            name=NAME,
            companion=True,
            coexist=True,
            replace=True,
            stream=True,
            crew=f"base{RUN}",
            spawn_point=at(self.base, 2, 0, 0),
        )
        self.bot.wait(lambda s: s.get("body_state") == "ready", timeout=40)
        kit(self.lab, player=NAME, inventory=TOOLS, gamemode="survival")

    def ask(self, intent, **args):
        reply = self.order(NAME, intent, args, Actor("api"))
        print("ORDER", intent, args, "->", str(reply)[:300], flush=True)
        if not reply["ok"]:
            raise RuntimeError(f"{intent} refused: {reply}")
        return reply["result"]

    def done(self, intent, seconds=240, **args):
        """The order carried out to its end: its record and the cells the bot stood in."""
        job = self.ask(intent, **args)["job"]["id"]
        trail, deadline = [], time.monotonic() + seconds
        while time.monotonic() < deadline:
            self.lab.state()
            state = self.bot.state()
            cell = feet_cell(state)
            if not trail or trail[-1] != cell:
                trail.append(cell)
            now = self.order(NAME, "job_status", {"job_id": job}, Actor("api"))
            record = now["result"]["job"]
            if record["state"] in ("succeeded", "failed", "cancelled"):
                return record, trail
            time.sleep(0.25)
        raise RuntimeError(f"{intent} did not end in {seconds} s: {record}")

    def chests(self):
        """{cell: {item: count}} of the chests by the base, from the world itself."""
        box = [at(self.base, -16, -3, -16), at(self.base, 16, 5, 16)]
        out = {}
        for row in jobs_client.region_dump(self.lab, box)["containers"]:
            print("CHEST", row, flush=True)
            held = {}
            contents = row["contents"]
            rows = contents.items() if isinstance(contents, dict) else [
                (s["item"], s["count"]) for s in contents
            ]  # fmt: skip
            for item, n in rows:
                held[item] = held.get(item, 0) + n
            out[tuple(row.get("pos") or row["cell"])] = held
        return out

    def seen(self):
        crews = self.lab.http("/crews")["crews"]
        mine = [c for c in crews if c["crew"] == f"base{RUN}"]
        return [s for c in mine for s in c["sightings"] if s["block"] == ORE]

    def run(self):
        x, y, z = self.base
        self.ask("remember_place", name="base", x=x, y=y, z=z)
        self.done("goto", x=x + LOOKOUT, y=y, z=z)
        first, _ = self.done("gather", item="coal", count=2)
        self.record("the near vein is mined", first["state"] == "succeeded", first)
        seen = self.seen()
        far = [s for s in seen if int(s["cell"].split(",")[0]) >= x + FAR_VEIN]
        self.record("the far vein is remembered", far, seen)

        self.done("goto", x=x, y=y, z=z)
        kit(self.lab, player=NAME, inventory=TOOLS)  # the coal it holds is not the haul
        haul, trail = self.done("gather", item="coal", count=12, store=True)
        self.record("the haul is brought in", haul["state"] == "succeeded", haul)
        aside = max(abs(cell[2] - z) for cell in trail)
        self.record(
            "it went to the far vein and nowhere else",
            max(c[0] for c in trail) >= x + FAR_VEIN - 6 and aside <= 8,
            f"aside={aside} east={max(c[0] for c in trail) - x}",
        )
        chests = self.chests()
        full = tuple(at(self.base, *FULL))
        made = [c for c in chests if c != full]
        stored = sum(chests[c].get(COAL, 0) for c in chests)
        self.record("the coal is in the base", stored >= 12, stored)
        self.record(
            "one new chest stands beside the full one",
            len(chests) == 2 and len(made) == 1 and math.dist(made[0], full) == 1,
            sorted(chests),
        )

        self.vein(NEAR_VEIN)
        self.vein(NEAR_VEIN - 20)
        again, trail = self.done("gather", item="coal", count=12, store=True)
        chests = self.chests()
        now = sum(chests[c].get(COAL, 0) for c in chests)
        self.record(
            "a second haul goes into the same chest",
            again["state"] == "succeeded" and len(chests) == 2 and now >= stored + 12,
            f"{stored} -> {now} in {sorted(chests)}",
        )

    def close(self):
        if self.bot is not None:
            try:
                self.order(NAME, "stop", {}, Actor("api"))
                self.bot.acknowledge(self.bot.send("despawn"), "despawned", timeout=10)
            finally:
                self.bot.close()
        if self.lab is not None:
            self.lab.acknowledge(self.lab.send("despawn"), "despawned", timeout=10)
            self.lab.close()


@script_run("base-chests")
def main() -> int:
    folder = results_folder()
    rows: list[dict] = []
    check = None
    with exclusive_arena():
        try:
            check = Check(folder)
            rows = check.rows
            check.open()
            check.run()
        except Exception as error:  # noqa: BLE001 - persist the driver error with the run
            record_crash(folder, rows, error)
        finally:
            if check is not None:
                check.close()
    return finish(folder, rows, "check-base-chests")


if __name__ == "__main__":
    sys.exit(main())
