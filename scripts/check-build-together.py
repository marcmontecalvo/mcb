# ruff: noqa: E501
"""Live check: several companions on one build at a player's word, as chat and /mcb give it (the mod's order desk).

Three companions stand by two chests with all a small house takes. The first is told to build it with the second; the third
joins later and is asked to take the roof; then the first is told to stop. The others finish the house, each says in chat what
it does, and nobody builds more than its share alone.
"""

import base64
import json
import struct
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
from mclab.companion_chat import bridge_chat_post
from mclab.companion_intents import Actor
from mclab.companion_orders import order_line
from mclab.paths import ROOT, SERVER
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

RUN = uuid.uuid4().hex[:6]
TEMPLATE = f"check-together-{RUN}"
SIZE, HEIGHT = 11, 5  # floor, three layers of wall and the roof
PLANKS = "minecraft:oak_planks"
CLEAR = [22, 10, 22]
HOUSE = (4, 0, 2)  # its corner, from the lab body's feet
WALL_S = 480
SPOTS = ((2, 0, 0), (0, 0, 3), (-2, 0, 0))
TOOLS = [
    {"item": f"minecraft:iron_{tool}", "count": 1}
    for tool in ("pickaxe", "axe", "shovel")
]


def house() -> dict:
    """A plank box with a doorway: enough blocks that a bot says how far it is."""
    blocks = []
    for y in range(HEIGHT):
        for z in range(SIZE):
            for x in range(SIZE):
                edge = x in (0, SIZE - 1) or z in (0, SIZE - 1)
                door = z == 0 and x == SIZE // 2 and y in (1, 2)
                blocks.append(int((y in (0, HEIGHT - 1) or edge) and not door))
    return {
        "schema": 1,
        "name": TEMPLATE,
        "size": [SIZE, HEIGHT, SIZE],
        "palette": ["minecraft:air", PLANKS],
        "blocks": base64.b64encode(struct.pack(f"<{len(blocks)}H", *blocks)).decode(),
    }


class Check:
    def __init__(self, folder):
        self.folder, self.rows = folder, []
        self.names = [f"{who}{RUN}" for who in ("Ann", "Ben", "Cid")]
        self.bots: dict[str, Bridge] = {}
        self.order = order_line()
        owners = json.loads((ROOT / "config/companion.json").read_text())["owners"]
        # a player who may command: what they say in chat reaches the desk like this
        self.owner = owners[0]
        self.log = SERVER / "logs/latest.log"
        self.log_start = self.log.stat().st_size
        self.shares: dict[str, set] = {}

    def record(self, case, ok, detail):
        print(f"RESULT {case} {'PASS' if ok else 'FAIL'} {detail}", flush=True)
        self.rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})

    def open(self):
        self.lab = open_bridge(self.folder)
        self.lab.budget = None
        self.origin = feet_cell(spawn_ready(self.lab))
        self.player = Actor(
            "chat", name="Owner", uuid=self.owner, position=tuple(self.origin)
        )
        kit(self.lab, at=self.origin, home=True, clear=CLEAR)
        chest = [
            {
                "offset": [dx, 0, -2],
                "state": "minecraft:chest[facing=south]",
                "contents": [{"item": item, "count": n}] * 8,
            }
            for dx, item, n in ((-1, PLANKS, 64), (1, "minecraft:scaffolding", 16))
        ]
        kit(self.lab, at=self.origin, place=chest)
        for name, spot in zip(self.names, SPOTS, strict=True):
            bridge = self.bots[name] = Bridge(self.folder / f"events-{name}.sqlite3")
            bridge.budget = None
            bridge.synchronize()
            bridge.lab, bridge.scoped = False, True
            bridge.send(
                "spawn",
                name=name,
                companion=True,
                coexist=True,
                replace=True,
                stream=True,
                spawn_point=at(self.origin, *spot),
            )
            bridge.wait(lambda s: s.get("body_state") == "ready", timeout=40)
            kit(self.lab, player=name, inventory=TOOLS, gamemode="survival")
        # a voice, as the companion host gives them, without a model behind it
        voices = [{"id": n, "name": n, "mode": "talker"} for n in self.names]
        bridge_chat_post()({"kind": "setup", "bots": voices, "prompt": ""})

    def ask(self, bot, intent, **args) -> dict:
        reply = self.order(bot, intent, args, self.player)
        print("ORDER", bot, intent, args, "->", str(reply)[:300], flush=True)
        return reply

    def state(self) -> dict:
        self.lab.state()
        for bridge in self.bots.values():
            bridge.state()
        return jobs_client.job_snapshot(self.lab, self.job)

    def until(self, predicate, seconds=WALL_S):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            snapshot = self.state()
            for body, part in (snapshot["state"].get("parts") or {}).items():
                self.shares.setdefault(body, set()).add(part)
            if predicate(snapshot):
                return snapshot
            time.sleep(0.25)
        return None

    def chat(self) -> list[str]:
        with self.log.open("rb") as log:
            log.seek(self.log_start)
            text = log.read().decode("utf-8", "replace")
        return [
            line.split("]: ", 1)[-1]
            for line in text.splitlines()
            if any(name in line for name in self.names) and "advancement" not in line
        ]

    def said(self, name, words) -> bool:
        return any(name in line and words in line for line in self.chat())

    def run(self):
        ann, ben, cid = self.names
        body = {name: self.bots[name].body_id for name in self.names}
        x, y, z = at(self.origin, *HOUSE)
        reply = self.ask(
            ann, "build", template=TEMPLATE, x=x, y=y, z=z, helpers=[ben], chests=True
        )
        self.record("the order is taken", reply["ok"], reply)
        if not reply["ok"]:
            return
        jobs = jobs_client.job_index(self.lab)["running"]
        self.job = next(j if isinstance(j, str) else j["id"] for j in jobs)
        two = self.until(lambda s: len(s["state"].get("bodies", {})) == 2, 30)
        self.record("the helper is on the same build", two, self.job)

        self.until(lambda s: (s["state"].get("done") or 0) >= 80)
        reply = self.ask(cid, "help", part="roof")
        three = self.until(lambda s: body[cid] in s["state"].get("bodies", {}), 30)
        self.record("a third joins it", reply["ok"] and three, reply)
        roof = self.until(
            lambda s: (s["state"].get("parts") or {}).get(body[cid]) == "the roof"
            or s["status"] != "RUNNING"
        )
        self.record(
            "it is given the roof",
            roof and roof["status"] == "RUNNING",
            self.shares,
        )

        reply = self.ask(ann, "stop")
        left = self.until(
            lambda s: s["state"].get("bodies", {}).get(body[ann], {}).get("state")
            == "left"
            or s["status"] != "RUNNING",
            30,
        )
        self.record(
            "the build goes on without the first",
            left and left["status"] == "RUNNING",
            {"status": left and left["status"], "reply": reply},
        )
        end = self.until(lambda s: s["status"] != "RUNNING")
        state = end["state"] if end else {}
        self.record(
            "the others finish the house",
            end
            and end["status"] == "DONE"
            and state.get("counts", {}).get("missing") == 0,
            {k: state.get(k) for k in ("stop", "counts", "done", "total")},
        )
        time.sleep(1)
        for line in self.chat():
            print("CHAT", line, flush=True)
        self.record(
            "the third says it takes the roof", self.said(cid, "I'll take the roof"), ""
        )
        self.record(
            "one says that the build is finished",
            sum("build is finished" in line for line in self.chat()) == 1,
            "",
        )
        self.record(
            "how far it is is said", any("done: " in line for line in self.chat()), ""
        )

    def close(self):
        for name, bridge in self.bots.items():
            try:
                self.order(name, "stop", {}, Actor("api"))
                bridge.acknowledge(bridge.send("despawn"), "despawned", timeout=10)
            finally:
                bridge.close()
        if getattr(self, "job", None):
            try:
                jobs_client.release_job(self.lab, self.job)
            except jobs_client.JobError:
                pass  # it was not finished, so nothing is kept
        self.lab.close()


@script_run("build-together")
def main() -> int:
    folder = results_folder()
    file = ROOT / "builds" / f"{TEMPLATE}.build.json"
    check = None
    rows: list[dict] = []
    with exclusive_arena():
        try:
            file.write_text(json.dumps(house()), encoding="utf-8")
            check = Check(folder)
            rows = check.rows
            check.open()
            check.run()
        except Exception as error:  # noqa: BLE001 - persist the driver error with the run
            record_crash(folder, rows, error)
        finally:
            file.unlink(missing_ok=True)
            if check is not None:
                check.close()
    return finish(folder, rows, "check-build-together")


if __name__ == "__main__":
    sys.exit(main())
