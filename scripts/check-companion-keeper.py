# ruff: noqa: E501
"""Live check: the mod keeps a companion in the world (CompanionKeeper and CompanionTender in mcb-body).

One companion body (``companion: true``, no position) beside the lab's own body, which lays the arena and hands out
the gear. The cases run in order, each on what the one before left:

- start: a companion that was never kept starts at the operator's spawn point.
- dress: gear put in its inventory is worn without being asked.
- guard: a guard setting changed in play is still set after a logout and a login.
- kept: the login comes back where it stood at the logout, not at the spawn point.
- taken over: a controller that comes back for a live body (its last process died) gets it at the first ask, once.
- death: after a fatal fall it comes back by itself and says where it died.
"""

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
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

CLEAR = [12, 6, 12]
WALL_S = 30  # every wait ends well inside it on a healthy server
SPOT = (3, 0, 0)  # the operator's spawn point, from the lab body's feet
MOVED = (6, 0, 3)  # where the companion stands when it logs out
FALL = 60  # blocks: a fall from here kills a body in iron
GEAR = [
    {"item": "minecraft:iron_helmet", "count": 1},
    {"item": "minecraft:iron_chestplate", "count": 1},
    {"item": "minecraft:iron_sword", "count": 1},
]
FLOOR = 13.0  # a guard floor_health no profile uses
# A player takes no damage until its client has loaded (ServerPlayer.isInvulnerableTo,
# connection.hasClientLoaded); a Carpet body never says so and waits out the 60-tick timeout.
CLIENT_LOAD_TICKS = 60


class Check:
    def __init__(self, folder):
        self.folder, self.rows = folder, []
        self.lab: Bridge | None = None
        self.companion: Bridge | None = None
        self.origin: list[int] | None = None
        self.name = (
            "Kp" + uuid.uuid4().hex[:10]
        )  # never kept before: the start case needs a companion with no memory

    def record(self, case, ok, detail):
        print(f"RESULT {case} {'PASS' if ok else 'FAIL'} {detail}", flush=True)
        self.rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})

    # ---- the bodies

    def open(self):
        self.lab = open_bridge(self.folder)
        self.origin = feet_cell(spawn_ready(self.lab))
        kit(self.lab, at=self.origin, home=True, clear=CLEAR)
        bridge = self.companion = Bridge(self.folder / "events-companion.sqlite3")
        bridge.budget = 12000
        bridge.synchronize()
        bridge.lab, bridge.scoped = False, True

    def login(self):
        """The companion's spawn as the host sends it: no position, the operator's spawn point beside the lab body."""
        payload = self.companion.send(
            "spawn",
            name=self.name,
            companion=True,
            coexist=True,
            replace=True,
            stream=True,
            spawn_point=at(self.origin, *SPOT),
        )
        self.companion.acknowledge(payload, "spawn_requested", timeout=10)
        return self.ready()

    def logout(self):
        payload = self.companion.send("despawn")
        self.companion.acknowledge(payload, "despawned", timeout=10)

    def ready(self) -> dict:
        return self.companion.wait(
            lambda s: s.get("body_state") == "ready", timeout=WALL_S
        )

    def feet(self) -> list[int]:
        return feet_cell(self.companion.state())

    def events(self, kind) -> list[dict]:
        return [
            event["data"] for event in self.companion.events if event["type"] == kind
        ]

    def next_event(self, kind, before: int) -> dict | None:
        """The first ``kind`` event after the ``before`` seen so far; None when none comes."""
        deadline = time.monotonic() + WALL_S
        while time.monotonic() < deadline:
            self.companion.state()
            found = self.events(kind)
            if len(found) > before:
                return found[before]
            time.sleep(0.05)
        return None

    def guard(self, **changes) -> dict:
        """The guard settings after ``changes``, sent the way the companion session sends them (a body op)."""
        return jobs_client.defense_set(self.companion, **changes)

    # ---- the cases

    def start(self):
        self.login()
        feet, spot = self.feet(), at(self.origin, *SPOT)
        self.record(
            "a companion never kept starts at the spawn point",
            feet == spot,
            {"feet": feet, "spawn_point": spot},
        )

    def dress(self):
        before = len(self.events("body_dressed"))
        kit(self.lab, player=self.name, inventory=GEAR)
        dressed = self.next_event("body_dressed", before)
        worn = (dressed or {}).get("worn", {})
        ok = dressed is not None and {
            "minecraft:iron_helmet",
            "minecraft:iron_chestplate",
        } <= set(map(str, worn.values()))
        self.record("gear it is given is worn unasked", ok, dressed)

    def guard_kept(self):
        set_to = self.guard(floor_health=FLOOR)
        moved = at(self.origin, *MOVED)
        kit(self.lab, player=self.name, at=moved, home=True)
        self.companion.ticks(
            5
        )  # a good stance on the ground: the keeper's last good cell
        self.logout()
        self.login()
        now = self.guard()  # no change: what the guard holds
        self.record(
            "a guard setting changed in play outlasts a logout",
            set_to["policy"]["floor_health"] == FLOOR
            and now["policy"]["floor_health"] == FLOOR,
            {"set": set_to, "after_login": now},
        )
        feet = self.feet()
        self.record(
            "the login is where it stood at the logout",
            feet == moved,
            {"feet": feet, "logged_out_at": moved},
        )

    def taken_over(self):
        """A spawn for a name still in the world: the old body leaves in the same call, so the new one is not refused."""
        stood = self.feet()
        try:
            self.login()
        except RuntimeError as refused:
            self.record("a live body is taken over at the first ask", False, refused)
            return
        self.companion.ticks(40)  # the old body's removal must not take the new one
        feet = self.feet()
        self.record(
            "a live body is taken over at the first ask",
            feet == stood,
            {"feet": feet, "stood_at": stood},
        )

    def death(self):
        died_before, back_before = (
            len(self.events("body_died")),
            len(self.events("body_respawned")),
        )
        self.companion.ticks(
            CLIENT_LOAD_TICKS
        )  # the login just before: a fall inside this window does no harm
        high = at(self.origin, 0, FALL, 0)
        kit(self.lab, player=self.name, at=high, home=True)
        died = self.next_event("body_died", died_before)
        back = self.next_event("body_respawned", back_before)
        self.record("a fatal fall is a death", died is not None, died)
        text = (back or {}).get("text", "")
        death = (back or {}).get("death") or []
        ok = (
            back is not None
            and text.startswith("I died at")
            and death[:1] == [high[0]]
            and death[2:] == [high[2]]
        )
        self.record("it comes back by itself and says where it died", ok, back)
        state = self.ready() if back is not None else {}
        self.record(
            "...and is ready again",
            state.get("body_state") == "ready",
            state.get("body_state"),
        )

    def close(self):
        for bridge in (self.companion, self.lab):
            if bridge is None:
                continue
            try:
                if bridge.body_name:
                    bridge.send("despawn")
            except Exception:  # noqa: BLE001 - cleanup must reach close
                pass
            finally:
                bridge.close()


CASES = ("start", "dress", "guard_kept", "taken_over", "death")


@script_run("companion-keeper")
def main(argv=None) -> int:
    check = Check(results_folder())
    with exclusive_arena():
        try:
            check.open()
            for case in CASES:
                getattr(check, case)()
        except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
            record_crash(check.folder, check.rows, error)
        finally:
            check.close()
    return finish(check.folder, check.rows, "check-companion-keeper")


if __name__ == "__main__":
    sys.exit(main())
