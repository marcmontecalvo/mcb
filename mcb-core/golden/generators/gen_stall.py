"""Topic 8: scripted progress sequences through mclab.progress_watch."""

from __future__ import annotations

import common as c
from common import rng, write

from mclab import progress_watch as pw
from mclab.progress_watch import ProgressWatch, StallError, WatchedBody


class Clock:
    def __init__(self):
        self.t = 0.0

    def __call__(self):
        return self.t


class ScriptBody:
    """Fake body: ops advance the clock by ``dt`` and move the feet by ``move``."""

    def __init__(self, clock, pos, escape, ended):
        self.clock, self.pos = clock, tuple(pos)
        self.escape_queue = None if escape is None else list(escape)
        self.escape_calls = []
        self.ended = ended
        self._last_op = None
        if escape is not None:
            self.escape_hole = self._escape
        if ended is not None:
            self.episode_ended = lambda: self.ended

    def position(self):
        return self.pos

    def _escape(self, target):
        self.escape_calls.append(list(target))
        return self.escape_queue.pop(0) if self.escape_queue else False

    def _op(self, target, *a, **k):
        s = self._step
        self.clock.t += s.get("dt", 0.0)
        mv = s.get("move", [0, 0, 0])
        self.pos = tuple(p + d for p, d in zip(self.pos, mv, strict=True))
        return s["ok"]

    goto_stance = walk_to = place_block = break_block = use_block = (
        lambda self, target, *a, **k: self._op(target)
    )


def run_sequence(name, source, steps, *, pos=(0.0, 64.0, 0.0), limit=None, max_stalls=None,
                 escape=None, ended=None, extra=None):
    clock, lines = Clock(), []
    kw = {}
    if limit is not None:
        kw["limit"] = limit
    if max_stalls is not None:
        kw["max_stalls"] = max_stalls
    watch = ProgressWatch(clock=clock, log=lines.append, **kw)
    body = ScriptBody(clock, pos, escape, ended)
    wb = WatchedBody(body, watch)
    rows = []
    for i, s in enumerate(steps):
        ne, nl, nlog, nesc = len(watch.events), len(watch.long_stops), len(lines), len(body.escape_calls)
        err = None
        t = s["t"]
        try:
            if t == "advance":
                clock.t += s["s"]
            elif t == "op":
                body._step = s
                tgt = tuple(s["target"]) if s.get("target") is not None else None
                getattr(wb, s["op"])(tgt)
            elif t == "check":
                watch.check(
                    body, s["op"], tuple(s["target"]) if s.get("target") is not None else None,
                    s["ok"], elapsed=s.get("elapsed"),
                    start_pos=tuple(s["start_pos"]) if s.get("start_pos") else None,
                )
            elif t == "progress":
                watch.progress(tuple(s["at"]))
            elif t == "reset":
                watch.reset()
            elif t == "set_pos":
                body.pos = tuple(s["pos"])
            elif t == "set_ended":
                body.ended = s["value"]
            elif t == "set_escape":
                body.escape_queue = list(s["results"])
            else:
                raise ValueError(t)
        except StallError as e:
            err = str(e)
        rows.append(
            {
                "step": i,
                "input": s,
                "clock_after": clock.t,
                "feet_after": list(body.pos),
                "stall_error": err,
                "new_events": c.ser(watch.events[ne:]),
                "new_long_stops": c.ser(watch.long_stops[nl:]),
                "new_log_lines": lines[nlog:],
                "escape_calls": body.escape_calls[nesc:],
                "state_after": {
                    "streak": watch._streak,
                    "key": c.ser(watch._key),
                    "spot": c.ser(watch._spot),
                    "spot_n": watch._spot_n,
                    "last": watch._last,
                    "at": c.ser(watch._at),
                },
            }
        )
        if err:
            break
    out = {
        "name": name,
        "source": source,
        "config": {
            "start_feet": list(pos),
            "limit": watch.limit,
            "max_stalls": watch.max_stalls,
            "escape_results": escape,
            "episode_ended": ended,
        },
        "steps": rows,
        "stopped_with_error": rows[-1]["stall_error"] if rows else None,
        "final_events": c.ser(watch.events),
        "final_long_stops": c.ser(watch.long_stops),
    }
    if extra:
        out.update(extra)
    return out


def op(o, target, ok, dt=0.0, move=(0, 0, 0)):
    return {"t": "op", "op": o, "target": list(target), "ok": ok, "dt": dt, "move": list(move)}


def adv(s):
    return {"t": "advance", "s": s}


def chk(o, target, ok, elapsed=None, start_pos=None):
    d = {"t": "check", "op": o, "target": list(target) if target is not None else None, "ok": ok}
    if elapsed is not None:
        d["elapsed"] = elapsed
    if start_pos is not None:
        d["start_pos"] = list(start_pos)
    return d


def scripted():
    S = []
    T = "tests/test_progress_watch.py::"
    P = "tests/test_site_prep.py::"
    S.append(run_sequence("long_failed_walk_not_progress", T + "test_a_long_failed_walk_is_not_progress_just_because_the_feet_moved",
                          [op("goto_stance", (40, 64, 0), False, 31.7, (19, 0, 0))]))
    S.append(run_sequence("failed_long_walks_in_a_row_stop", T + "test_failed_long_walks_in_a_row_stop_the_run_instead_of_hiding_as_slow_ops",
                          [op("goto_stance", (90, 64, 0), False, 30.0, (3, 0, 0))] * 10))
    S.append(run_sequence("quick_failed_walk_nearer_is_progress", T + "test_a_quick_failed_walk_that_got_nearer_is_progress",
                          [op("goto_stance", (90, 64, 0), False, 2.0, (3, 0, 0))] * 5))
    S.append(run_sequence("successful_slow_walk_slow_op", T + "test_a_successful_slow_walk_is_still_a_recovered_slow_op",
                          [op("goto_stance", (40, 64, 0), True, 31.7, (19, 0, 0))]))
    S.append(run_sequence("failed_walk_moved_away", T + "test_a_failed_walk_that_moved_away_is_not_progress",
                          [op("goto_stance", (40, 64, 0), False, 1.0, (-3, 0, 0)), adv(6),
                           op("goto_stance", (40, 64, 0), False, 1.0, (-3, 0, 0))]))
    pit = dict(pos=(0, 0, 0), escape=[])
    S.append(run_sequence("stall_recovers_then_fails_visibly", P + "test_stall_over_five_seconds_recovers_then_fails_visibly",
                          [op("break_block", (1, 1, 1), False)] + [x for _ in range(10) for x in (adv(6), op("break_block", (1, 1, 1), False))], **pit))
    S.append(run_sequence("one_thirty_second_pause_dead", P + "test_one_thirty_second_pause_stops_the_run",
                          [op("break_block", (1, 1, 1), False), adv(31), op("break_block", (1, 1, 1), False)], **pit))
    S.append(run_sequence("successful_escape_resets_streak", P + "test_successful_escape_resets_stall_streak_and_records_outcome",
                          [chk("walk_to", (1, 0, 0), False)] + [x for _ in range(5) for x in (adv(6), chk("walk_to", (1, 0, 0), False))],
                          pos=(0, 0, 0), escape=[True] * 5))
    S.append(run_sequence("short_wait_not_a_stall", P + "test_short_wait_or_progress_is_not_a_stall",
                          [op("break_block", (1, 1, 1), False), adv(4.9), op("break_block", (1, 1, 1), False),
                           adv(4.9), op("break_block", (1, 1, 1), True), adv(4.9), op("break_block", (1, 1, 1), False)], **pit))
    S.append(run_sequence("different_targets_no_streak_escalation", P + "test_different_unreachable_targets_do_not_escalate_to_a_stall_failure",
                          [op("break_block", (1, 1, 1), False)] + [x for i in range(6) for x in (adv(6), op("break_block", (1 + i, 1, 1), False))],
                          max_stalls=3, **pit))
    S.append(run_sequence("trapped_at_one_spot", P + "test_stalls_at_one_spot_on_different_targets_stop_as_trapped",
                          [{"t": "progress", "at": [0, 64, 0]}] + [x for i in range(pw.SPOT_STALLS + 1) for x in (adv(10), chk("goto_stance", (i, 70, 0), False))],
                          pos=(0, 64, 0)))
    S.append(run_sequence("episode_ended", P + "test_a_stall_after_the_lab_episode_ended_says_so_at_once",
                          [{"t": "progress", "at": [0, 69, 0]}, adv(10), chk("goto_stance", (3, 73, 0), False)],
                          pos=(0, 69, 0), ended=True))
    # variations written by hand on the same machinery
    S.append(run_sequence("first_op_clock_starts_at_op_start", "hand-written",
                          [chk("break_block", (1, 1, 1), False, elapsed=7.0)], pos=(0, 0, 0)))
    S.append(run_sequence("first_op_start_pos_used_for_movement", "hand-written",
                          [chk("walk_to", (10, 0, 0), True, elapsed=1.0, start_pos=(5, 0, 0))], pos=(5.2, 0, 0)))
    S.append(run_sequence("place_ok_resets_streak", "hand-written",
                          [op("place_block", (1, 1, 1), False), adv(6), op("place_block", (1, 1, 1), False),
                           adv(6), op("place_block", (1, 1, 1), True), adv(6), op("place_block", (1, 1, 1), False)],
                          pos=(0, 0, 0), escape=[False, False]))
    S.append(run_sequence("same_target_three_windows_no_escape", "hand-written",
                          [op("use_block", (2, 2, 2), False)] + [x for _ in range(4) for x in (adv(6), op("use_block", (2, 2, 2), False))], pos=(0, 0, 0)))
    S.append(run_sequence("max_stalls_two", "hand-written",
                          [op("break_block", (2, 2, 2), False)] + [x for _ in range(4) for x in (adv(6), op("break_block", (2, 2, 2), False))],
                          max_stalls=2, pos=(0, 0, 0), escape=[False] * 4))
    S.append(run_sequence("custom_limit_two_seconds", "hand-written",
                          [op("break_block", (2, 2, 2), False), adv(2.5), op("break_block", (2, 2, 2), False)],
                          limit=2.0, pos=(0, 0, 0)))
    S.append(run_sequence("exactly_limit_is_not_a_stall", "hand-written",
                          [op("break_block", (2, 2, 2), False), adv(5.0), op("break_block", (2, 2, 2), False), adv(0.01),
                           op("break_block", (2, 2, 2), False)], pos=(0, 0, 0)))
    S.append(run_sequence("reset_forgets_streak", "hand-written",
                          [op("break_block", (2, 2, 2), False), adv(6), op("break_block", (2, 2, 2), False), {"t": "reset"},
                           adv(6), op("break_block", (2, 2, 2), False), adv(6), op("break_block", (2, 2, 2), False)],
                          pos=(0, 0, 0), escape=[False, False, False]))
    S.append(run_sequence("break_refusals_do_not_count_for_spot", "hand-written",
                          [{"t": "progress", "at": [0, 64, 0]}] + [x for i in range(6) for x in (adv(10), chk("break_block", (i, 70, 0), False))],
                          pos=(0, 64, 0)))
    S.append(run_sequence("dead_but_walked_far_is_not_dead", "hand-written",
                          [op("goto_stance", (50, 64, 0), False, 31.0, (20, 0, 0))], pos=(0, 64, 0)))
    S.append(run_sequence("dead_not_moved_walk", "hand-written",
                          [op("goto_stance", (50, 64, 0), False, 0.0), adv(31), op("goto_stance", (50, 64, 0), False, 0.0)], pos=(0, 64, 0)))
    S.append(run_sequence("slow_successful_place_logged", "hand-written",
                          [op("place_block", (1, 65, 1), True, 12.0), op("break_block", (1, 65, 1), True, 5.0), op("use_block", (1, 65, 1), True, 5.01)],
                          pos=(0, 64, 0)))
    S.append(run_sequence("episode_ended_set_midway", "hand-written",
                          [op("break_block", (1, 1, 1), False), adv(6), op("break_block", (1, 1, 1), False),
                           {"t": "set_ended", "value": True}, adv(6), op("break_block", (1, 1, 1), False)],
                          pos=(0, 0, 0), ended=False))
    S.append(run_sequence("escape_fails_then_succeeds", "hand-written",
                          [op("walk_to", (3, 0, 0), False)] + [x for _ in range(4) for x in (adv(6), op("walk_to", (3, 0, 0), False))],
                          pos=(0, 0, 0), escape=[False, True, False, False]))
    return S


def seeded(n):
    out = []
    ops = ["goto_stance", "walk_to", "place_block", "break_block", "use_block"]
    for i in range(n):
        seed = f"stall-v1|{i}"
        r = rng(seed)
        escape = r.choice([None, [], [True, False, True, False, False, True], [False] * 8])
        ended = r.choice([None, False])
        steps = [{"t": "progress", "at": [0, 64, 0]}]  # reset() before any progress/check leaves _at None and the next check raises TypeError
        targets = [(r.randint(-3, 3), 64, r.randint(-3, 3)) for _ in range(3)]
        for _ in range(r.randint(10, 24)):
            k = r.random()
            if k < 0.45:
                steps.append(op(r.choice(ops), r.choice(targets), r.random() < 0.3,
                                round(r.choice([0, 0.5, 1, 2, 4, 6, 6, 8, 12, 31]) + r.random() * 0.5, 2),
                                (round(r.choice([0, 0, 0, 0.4, 1, -1, 2.5]), 2), 0, round(r.choice([0, 0, 1, -2]), 2))))
            elif k < 0.7:
                steps.append(adv(round(r.choice([1, 3, 5, 6, 7, 10, 35]) * 1.0, 1)))
            elif k < 0.8:
                steps.append(chk(r.choice(ops), r.choice(targets), r.random() < 0.3,
                                 elapsed=r.choice([None, 1.0, 6.0, 40.0])))
            elif k < 0.86:
                steps.append({"t": "progress", "at": [r.randint(-2, 2), 64, r.randint(-2, 2)]})
            elif k < 0.9:
                steps.append({"t": "reset"})
            elif k < 0.95:
                steps.append({"t": "set_pos", "pos": [r.randint(-3, 3) + 0.5, 64.0, r.randint(-3, 3) + 0.5]})
            else:
                steps.append({"t": "set_escape", "results": [r.random() < 0.5 for _ in range(3)]})
        out.append(run_sequence(f"seeded_{i}", f"seed {seed}", steps,
                                limit=r.choice([None, None, 3.0]), max_stalls=r.choice([None, None, 2, 5]),
                                escape=escape, ended=ended, extra={"seed": seed}))
    return out


def main():
    seqs = scripted()
    seqs += seeded(30 - len(seqs))
    assert len(seqs) == 30
    kinds = {}
    for s in seqs:
        e = s["stopped_with_error"]
        k = "none" if not e else e.split(":")[0].split(" for ")[0]
        kinds[k] = kinds.get(k, 0) + 1
    print(kinds, sum(len(s["steps"]) for s in seqs), "steps")
    p = write("stall", "progress_watch", {
        "function": "mclab.progress_watch.ProgressWatch(limit=5.0, max_stalls=3, clock, log).check(body, op, target, ok, *, elapsed=None, start_pos=None); "
                    "progress(at); reset(); WatchedBody(body, watch) wrapping goto_stance/walk_to/place_block/break_block/use_block",
        "constants": {"STALL_SECONDS": pw.STALL_SECONDS, "DEAD_SECONDS": pw.DEAD_SECONDS, "MAX_STALLS": pw.MAX_STALLS,
                      "SPOT_STALLS": pw.SPOT_STALLS, "MOVE_BLOCKS": pw.MOVE_BLOCKS},
        "sequences": seqs,
    }, depth=4)
    print(p.name, p.stat().st_size)


main()
