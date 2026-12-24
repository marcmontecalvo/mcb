# ruff: noqa: E501
"""Live check: the companion's Java jobs (goto and follow; queue, replace and job_stop) over three coexisting bodies:
two followers and a leader, who is the player they go to and follow."""

import argparse
import math
import sys
import time
import uuid

from live_common import (
    at,
    call,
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
from mclab.jobs_client import JobError
from mclab.recorder import exclusive_arena
from mclab.run_launch import script_run

# Job ids stay unique for the server's launch: a fresh one per run, so the check runs twice per launch.
RUN = uuid.uuid4().hex[:8]
CASES = (
    "goto_place", "goto_player", "goto_unseen", "follow_walker", "follow_two", "follow_logout", "guard_player", "guard_post",
    "follow_leaves", "cornered", "cornered_apart", "stop_walk", "stop_edit", "replace", "queue",
)  # fmt: skip
WALL_S = 40  # every case ends well inside it on a healthy server
FOLLOW = 3  # blocks behind the leader
NEAR = (
    FOLLOW + 1.5
)  # a follower stands within its distance and the block it waits before walking again
BEHIND = 9.0  # the furthest a follower may fall behind someone who walks
STILL_TICKS = 20
EAST = 18  # how far the leader walks
CLEAR = [24, 6, 9]


def options(argv):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--only", nargs="+", choices=CASES, help="run only these cases")
    return parser.parse_args(argv)


def gap(a: dict, b: dict) -> float:
    return math.dist(a["body"]["position"], b["body"]["position"])


class Check:
    """The three bodies, the arena round the first one's spawn, and the rows of the report."""

    def __init__(self, folder):
        self.folder, self.rows = folder, []
        self.bridges: dict[str, Bridge] = {}
        self.away: dict[str, str] = {}  # the player names of bodies logged out
        self.origin: list[int] | None = None
        self.job: str | None = None  # the one a case started last

    # ---- the report

    def record(self, case, ok, detail):
        print(f"RESULT {case} {'PASS' if ok else 'FAIL'} {detail}", flush=True)
        self.rows.append({"case": case, "pass": bool(ok), "detail": str(detail)})

    # ---- the bodies

    def spawn(self):
        first = self.bridges["first"] = open_bridge(self.folder)
        self.origin = feet_cell(spawn_ready(first))
        for name, z in (("second", 2), ("leader", -2)):
            bridge = self.bridges[name] = Bridge(self.folder / f"events-{name}.sqlite3")
            bridge.budget = 12000
            bridge.synchronize()
            bridge.lab, bridge.scoped = False, True
            self.enter(name, 2, z)

    def enter(self, name, dx, dz):
        """Logs the body in; one that logged out comes back as the same player."""
        x, y, z = at(self.origin, dx, 0, dz)
        bridge = self.bridges[name]
        bridge.send(
            "spawn",
            name=self.away.pop(name, None) or bridge.body_name,
            position=[x + 0.5, y, z + 0.5],
            coexist=True,
            replace=True,
            stream=True,
        )
        bridge.wait(lambda s: s.get("body_state") == "ready", timeout=40)

    def leave(self, name):
        bridge = self.bridges[name]
        # despawn forgets the name, and a relog under a new one is somebody else
        self.away[name] = bridge.body_name
        payload = bridge.send("despawn")
        bridge.acknowledge(payload, "despawned", timeout=10)

    def body(self, name) -> str:
        return self.bridges[name].body_id

    def player(self, name) -> str:
        return self.bridges[name].body_name

    def states(self) -> dict:
        return {name: bridge.state() for name, bridge in self.bridges.items()}

    def to_leader(self, *names) -> list[float]:
        states = self.states()
        return [round(gap(states[n], states["leader"]), 1) for n in names]

    def home(self, *, place=()):
        """Every body free, on its spot (first at 0, second and leader beside it), and the arena bare."""
        for name in self.bridges:
            self.stop(name)
        first = self.bridges["first"]
        kit(first, at=self.origin, home=True, clear=CLEAR)
        for name, z in (("second", 2), ("leader", -2)):
            kit(
                first,
                player=self.player(name),
                at=at(self.origin, 0, 0, z),
                home=True,
            )
        if place:
            kit(first, at=self.origin, place=list(place))
        kit(
            first,
            inventory=[
                {"item": "minecraft:diamond_pickaxe", "count": 1},
                {"item": "minecraft:cobblestone", "count": 32},
            ],
        )
        for bridge in self.bridges.values():
            bridge.ticks(2)
            bridge.wait(lambda s: s.get("body_state") == "ready", timeout=10)

    # ---- the jobs

    def start(self, kind, bodies, *, name="", **payload) -> str:
        self.job = f"check-companion-{RUN}-{uuid.uuid4().hex[:6]}{name}"
        jobs_client.start_job(
            self.bridges["first"],
            self.job,
            kind,
            [self.body(b) for b in bodies],
            **payload,
        )
        return self.job

    def follow(self, *bodies, **fields):
        return self.start(
            "follow",
            bodies,
            player=self.player("leader"),
            distance=FOLLOW,
            **fields,
        )

    def go(self, body, dx, dz=0, **fields):
        target = {"pos": at(self.origin, dx, 0, dz)}
        return self.start("goto", [body], target=target, radius=1, **fields)

    def snapshot(self, job=None) -> dict:
        return jobs_client.job_snapshot(self.bridges["first"], job or self.job)

    def stop(self, name) -> dict:
        return jobs_client.stop_job(self.bridges["first"], self.body(name), "check")

    def until(self, predicate, seconds=WALL_S):
        """The first true value of ``predicate``, every body polled meanwhile; None when it never comes."""
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            self.states()
            value = predicate()
            if value:
                return value
            time.sleep(0.05)
        return None

    def ended(self, job=None) -> dict:
        """The job's snapshot once it is over (or as it stands when it never is)."""
        job = job or self.job
        self.until(lambda: self.snapshot(job)["status"] not in ("RUNNING", "QUEUED"))
        return self.snapshot(job)

    def stage(self, wanted, seconds=WALL_S):
        return self.until(lambda: self.snapshot()["state"]["stage"] == wanted, seconds)

    def lead(self, dx, dz=0) -> int:
        """The leader starts walking there by itself; the sequence to wait for."""
        return jobs_client.send_goto(
            self.bridges["leader"],
            jobs_client.near(at(self.origin, dx, 0, dz), 1),
        )

    def rests(self, name) -> bool:
        """The body holds still for a second and takes direct ops again."""
        bridge = self.bridges[name]
        bridge.ticks(5)
        before = bridge.state()["body"]["position"]
        bridge.ticks(STILL_TICKS)
        still = math.dist(before, bridge.state()["body"]["position"]) < 0.05
        reply = call(bridge, "equip", item="minecraft:cobblestone")
        return still and reply["type"] == "equip_done"

    # ---- the cases

    def goto_place(self):
        self.go("first", EAST)
        end = self.ended()
        where = end["state"]["bodies"][self.body("first")]["end_pose"]
        self.record(
            "goto a place ends there",
            end["status"] == "DONE"
            and end["state"]["stage"] == "arrived"
            and math.dist(where, at(self.origin, EAST, 0, 0)) < 3,
            end,
        )

    def goto_player(self):
        sequence = self.lead(EAST)
        job = self.start(
            "goto", ["first"], target={"player": self.player("leader")}, radius=2
        )
        # P1-9: the largest gap while the leader walks, not only the one at the end
        furthest = 0.0

        def over():
            nonlocal furthest
            furthest = max(furthest, *self.to_leader("first"))
            return self.snapshot(job)["status"] not in ("RUNNING", "QUEUED")

        self.until(over)
        end = self.snapshot(job)
        jobs_client.wait_goto(self.bridges["leader"], sequence)
        # A goto that "arrives" where the player was when it started stops sampling
        # early (run 20261206T050233181566Z: furthest 2.0 while the end gap was 16.9):
        # the gap once the leader has stopped counts too.
        final = self.to_leader("first")
        furthest = max(furthest, *final)
        self.record(
            "goto a walking player ends beside them",
            end["status"] == "DONE" and final[0] < 6,
            [end["state"], final],
        )
        self.record(
            "...and keeps up on the way",
            furthest <= BEHIND,
            f"furthest {round(furthest, 1)}",
        )

    def goto_unseen(self):
        self.start("goto", ["first"], target={"player": "NobodyHere"}, radius=2)
        end = self.ended()
        self.record(
            "goto a player nobody sees fails not_seen",
            end["status"] == "FAILED" and end["state"]["reason"] == "not_seen",
            end["state"],
        )

    def follow_case(self, case, *followers):
        self.follow(*followers)
        furthest = 0.0
        for dx, dz in ((EAST, 0), (EAST, 4), (4, -3)):
            walk = self.lead(dx, dz)
            arrived = []

            def walking(walk=walk, arrived=arrived):
                nonlocal furthest
                furthest = max(furthest, *self.to_leader(*followers))
                arrived[:] = [
                    e
                    for e in self.bridges["leader"].events
                    if e["type"] in ("goto_done", "goto_failed")
                    and int(e["data"].get("request_sequence", -1)) == walk
                ]
                return arrived

            self.until(walking)
            if not arrived or arrived[0]["type"] != "goto_done":
                raise RuntimeError(f"the leader did not get to {dx} {dz}: {arrived}")
        waited = self.stage("waiting", 10)
        gaps = self.to_leader(*followers)
        # the second follower keeps off the first: each stands one block further out
        allowed = [NEAR + k for k in range(len(followers))]
        state = self.snapshot()["state"]
        self.record(
            f"{case}: stays close",
            furthest <= BEHIND + len(followers) - 1,
            f"furthest {furthest}",
        )
        self.record(
            f"{case}: ends beside them, waiting",
            waited and all(g <= a for g, a in zip(gaps, allowed, strict=True)),
            [gaps, state],
        )
        self.record(
            f"{case}: still runs until it is stopped",
            self.snapshot()["status"] == "RUNNING",
            self.snapshot()["status"],
        )

    def follow_walker(self):
        self.follow_case("follow", "first")

    def follow_two(self):
        self.follow_case("two followers", "first", "second")

    def follow_logout(self):
        self.follow("first")
        self.stage("waiting", 10)
        self.leave("leader")
        lost = self.stage("lost sight", 10)
        state = self.snapshot()["state"]
        self.record(
            "a leader who logs out is waited for",
            lost and state["online"] is False and state["seen"] is False,
            state,
        )
        self.enter("leader", 10, 0)
        back = self.stage("waiting")
        self.record(
            "...and followed again when they are back",
            back and self.to_leader("first")[0] <= NEAR,
            [self.snapshot()["state"], self.to_leader("first")],
        )

    def ward_case(self, kind, **payload):
        """The leader stands EAST - 4 blocks off and the bot, with a sword, does its job."""
        kit(
            self.bridges["first"],
            player=self.player("leader"),
            at=at(self.origin, EAST - 4, 0, 0),
            home=True,
        )
        kit(
            self.bridges["first"],
            inventory=[{"item": "minecraft:iron_sword", "count": 1}],
        )
        self.start(kind, ["first"], **payload)

    def husk(self):
        """The husk, asleep until hit, out of the bot's own threat radius and inside its ward's."""
        kit(
            self.bridges["first"],
            player=self.player("leader"),
            summon=[{"entity": "minecraft:husk", "offset": [10, 0, 0], "awake": False}],
        )

    def killed(self, seconds=WALL_S) -> list:
        """The fights of this job's self-defence that ended with a kill."""
        kills = []

        def look():
            kills[:] = [
                e["data"]
                for e in self.bridges["first"].events
                if e["type"] == "defense_step"
                and e["data"].get("job") == self.job
                and e["data"].get("kills")
            ]
            return kills

        self.until(look, seconds)
        return kills

    def guard_player(self):
        self.ward_case(
            "guard", target={"player": self.player("leader")}, distance=FOLLOW
        )
        self.stage("waiting", 15)
        self.husk()
        kills = self.killed()
        self.record("a guard kills what comes near its player", kills, kills)
        back = self.stage("waiting", 15)
        self.record(
            "...and stands beside them again",
            back and self.to_leader("first")[0] <= NEAR,
            [self.snapshot()["state"], self.to_leader("first")],
        )

    def guard_post(self):
        post = at(self.origin, 4, 0, 0)
        self.ward_case("guard", target={"pos": post}, distance=2)
        self.stage("waiting", 15)
        # the leader defends itself too, so it stands where the husk is not
        kit(
            self.bridges["first"],
            player=self.player("leader"),
            at=at(self.origin, -10, 0, 0),
            home=True,
        )
        kit(
            self.bridges["first"],
            summon=[{"entity": "minecraft:husk", "offset": [12, 0, 0]}],
        )
        kills = self.killed()
        self.record("a guard kills what comes near its post", kills, kills)
        self.stage("waiting", 15)
        self.bridges["first"].ticks(20)
        stood = self.bridges["first"].state()["body"]["position"]
        self.record(
            "...and is back at it", math.dist(stood, post) <= 4.5, [stood, post]
        )

    def follow_leaves(self):
        self.ward_case("follow", player=self.player("leader"), distance=8)
        self.stage("waiting", 15)
        self.husk()
        self.record("a follower leaves what is far from it", not self.killed(5), "")

    def tunnel(self, *extra):
        """The bot, a pickaxe its only arm, in the dead end of a stone tunnel."""
        stone = [[x, y, z] for x in range(-1, 9) for y in (0, 1) for z in (-1, 1)]
        stone += [[x, 2, 0] for x in range(-1, 9)] + [[-1, 0, 0], [-1, 1, 0]]
        first = self.bridges["first"]
        kit(
            first,
            at=self.origin,
            place=[{"state": "minecraft:stone", "offset": c} for c in stone]
            + list(extra),
        )
        kit(first, inventory=[{"item": "minecraft:iron_pickaxe", "count": 1}])
        first.ticks(5)

    def spider(self):
        """Comes once the job runs: a body that already defends itself is not free for a new one."""
        kit(
            self.bridges["first"],
            summon=[
                {"entity": "minecraft:cave_spider", "offset": [5, 0, 0], "awake": False}
            ],
        )

    def defended(self) -> list:
        """What this job's self-defence did, step by step."""
        return [
            {k: e["data"].get(k) for k in ("action", "end", "reason", "no_gain", "weapon", "kills", "ticks")}
            for e in self.bridges["first"].events
            if e["type"] == "defense_step" and e["data"].get("job") == self.job
        ]  # fmt: skip

    def cornered(self):
        """Issue 147: it stood there for good, running on the spot. Whether it digs past the spider or kills it is its choice."""
        self.tunnel()
        self.go("first", 12)
        self.spider()
        end, steps = self.ended(), self.defended()
        self.record(
            "an unarmed bot in a dead end gets out and ends its job",
            end["status"] == "DONE" and len(steps) > 0,
            [end["status"], steps],
        )

    def cornered_apart(self):
        """The spider is behind bars: neither reaches the other, and the bot has to dig its way past."""
        bars = [{"state": "minecraft:iron_bars", "offset": [4, y, 0]} for y in (0, 1)]
        self.tunnel(*bars)
        self.go("first", 12)
        self.spider()
        end, steps = self.ended(), self.defended()
        self.record(
            "a spider behind bars does not hold the job up",
            end["status"] == "DONE" and len(steps) > 0,
            [end["status"], steps],
        )

    def stop_walk(self):
        self.go("first", EAST)
        self.until(lambda: self.snapshot()["state"].get("gap", EAST) < EAST - 4)
        stopped = self.stop("first")
        end = self.snapshot()
        self.record(
            "job_stop ends a walk and names its job",
            stopped["stopped"] == self.job
            and end["status"] == "CANCELLED"
            and end["state"]["gap"] > 4,
            [stopped, end["state"]],
        )
        self.record("...and the body rests where it is", self.rests("first"), "")

    def stop_edit(self):
        # the body sealed in a stone shell: the way out is through it
        around = [(x, z) for x in (-1, 0, 1) for z in (-1, 0, 1)]
        shell = [(x, y, z) for x, z in around for y in (0, 1) if (x, z) != (0, 0)]
        shell += [(x, 2, z) for x, z in around]
        self.home(
            place=[{"state": "minecraft:stone", "offset": list(c)} for c in shell]
        )
        box = [at(self.origin, -3, -2, -3), at(self.origin, 3, 4, 3)]

        def cells():
            dump = jobs_client.region_dump(self.bridges["first"], box)
            return sorted(map(tuple, dump["cells"]))

        whole = cells()
        self.go("first", EAST)
        edited = self.until(lambda: cells() != whole)
        self.stop("first")
        self.record(
            "job_stop ends a walk at its edits",
            edited and self.rests("first") and self.snapshot()["status"] == "CANCELLED",
            self.snapshot()["state"],
        )
        left = cells()
        self.bridges["first"].ticks(60)
        self.record("...and nothing more is edited", cells() == left, len(left))

    def replace(self):
        old = self.follow("first")
        try:
            self.go("first", EAST)
            self.record("a start on a busy body is refused", False, "accepted")
        except JobError as error:
            self.record(
                "a start on a busy body is refused", "job" in error.reason, error
            )
        self.go("first", 6, replace=True)
        self.record(
            "replace ends the job it replaces",
            self.snapshot(old)["status"] == "CANCELLED",
            self.snapshot(old)["status"],
        )
        end = self.ended()
        self.record("...and runs itself", end["status"] == "DONE", end["state"])

    def queue(self):
        running = self.go("first", 8)
        waiting = self.go("first", 0, when="queue")
        index = jobs_client.job_index(self.bridges["first"])
        self.record(
            "a queued job is listed behind the running one",
            running in index["running"]
            and any(q["id"] == waiting for q in index["queued"])
            and self.snapshot(waiting)["status"] == "QUEUED",
            index,
        )
        first, second = self.ended(running), self.ended(waiting)
        self.record(
            "...and starts when the body is free",
            first["status"] == second["status"] == "DONE",
            [first["status"], second["status"], second["state"]],
        )
        running = self.go("first", 8)
        waiting = self.go("first", 0, when="queue")
        stopped = self.stop("first")
        self.record(
            "job_stop drops the queued ones with it",
            stopped["stopped"] == running and waiting in stopped["cancelled"],
            stopped,
        )

    def close(self):
        for name in self.bridges:
            try:
                self.stop(name)
            except Exception:  # noqa: BLE001 - cleanup must reach despawn
                pass
        try:
            if self.origin is not None:
                kit(self.bridges["first"], at=self.origin, clear=CLEAR)
        except Exception:  # noqa: BLE001
            pass
        for bridge in reversed(list(self.bridges.values())):
            try:
                if bridge.body_name:
                    bridge.send("despawn")
            finally:
                bridge.close()


@script_run("companion-jobs")
def main(argv=None) -> int:
    args = options(sys.argv[1:] if argv is None else argv)
    check = Check(results_folder())
    with exclusive_arena():
        try:
            check.spawn()
            for case in args.only or CASES:
                check.home()
                getattr(check, case)()
        except Exception as error:  # noqa: BLE001 - keep the evidence of a crashed driver
            record_crash(check.folder, check.rows, error)
        finally:
            check.close()
    return finish(check.folder, check.rows, "check-companion-jobs")


if __name__ == "__main__":
    sys.exit(main())
