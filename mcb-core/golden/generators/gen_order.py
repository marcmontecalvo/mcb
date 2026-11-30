"""Topic 4: single-bot placement order (build_order_sim oracle), call snapshots, _gate."""

from __future__ import annotations

import copy
import hashlib
import json

import common as c
from common import FIXTURES, fixture_name, load_build, rng, sha256, write

from mclab import build_order_sim as bos
from mclab import build_plan as bp
from mclab.build_plan import Template

SAMPLES = 40
GATE_CASES = 200
GATE_EXTRA_STATES = [
    "minecraft:sand", "minecraft:gravel", "minecraft:oak_log[axis=x]", "minecraft:oak_log[axis=y]",
    "minecraft:oak_log[axis=z]", "minecraft:water[level=0]", "minecraft:torch",
    "minecraft:wall_torch[facing=north]", "minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]",
]
FACT_KEYS4 = ("item", "gravity", "needs_support", "full_cube")


def trimmed_facts(blocks):
    return {
        i: {k: f[k] for k in FACT_KEYS4 if k in f} for i, f in sorted(blocks.items())
    }


def phase_of(a):
    if isinstance(a, bp.Place):
        if bp._is_door(a.state):
            return "door"
        return "detail" if bp.is_detail(a.state) else "structure"
    return {"Break": "break", "Use": "use", "Scaffold": "scaffold"}.get(
        type(a).__name__, type(a).__name__.lower()
    )


def world_form(w):
    return {
        "kind": "flat_ground",
        "ground_y": w.ground_y,
        "ground": w.ground,
        "overrides": c.world_cells(dict(w.cells)),
    }


class Recorder:
    def __init__(self, sample_idx):
        self.sample_idx = set(sample_idx)
        self.calls = 0
        self.batches = []
        self.snaps = {}
        self._applied = set()
        self.digest = hashlib.sha256()

    def install(self):
        self.orig_next = bp.next_actions
        self.orig_apply = bos._apply

        def next_actions(template, world, blocks, inv, **kw):
            idx = self.calls
            self.calls += 1
            pre = None
            if idx in self.sample_idx:
                pre = {
                    "world": world_form(world),
                    "inventory": dict(inv),
                    "scaffolds_before": copy.copy(kw.get("scaffolds") or set()),
                    "skipped": copy.copy(kw.get("skipped") or set()),
                    "kwargs": {
                        k: v for k, v in kw.items() if k not in ("scaffolds", "skipped")
                    },
                    "world_obj": copy.deepcopy(world),
                    "inv_obj": dict(inv),
                    "scaf_obj": copy.copy(kw.get("scaffolds") or set()),
                    "skip_obj": copy.copy(kw.get("skipped") or set()),
                }
            acts = self.orig_next(template, world, blocks, inv, **kw)
            self._applied = set()
            self.batches.append((idx, kw.get("near"), kw.get("focus"), acts, self._applied))
            for a in acts:
                self.digest.update(json.dumps(c.ser(a), sort_keys=True).encode())
            if pre is not None:
                pre["scaffolds_after"] = copy.copy(kw.get("scaffolds") or set())
                pre["output"] = acts
                self.snaps[idx] = pre
            return acts

        def apply(world, act, inv):
            self._applied.add(id(act))
            return self.orig_apply(world, act, inv)

        bp.next_actions = next_actions
        bos._apply = apply

    def uninstall(self):
        bp.next_actions = self.orig_next
        bos._apply = self.orig_apply


def run(template, blocks, sample_idx, **plan):
    rec = Recorder(sample_idx)
    rec.install()
    try:
        res = bos.simulate(template, blocks, **plan)
    finally:
        rec.uninstall()
    return rec, res


def seq_rows(rec):
    rows = []
    for idx, near, focus, acts, applied in rec.batches:
        rows.append(
            {
                "call": idx,
                "near": c.ser(near),
                "focus": c.ser(focus),
                "actions": [
                    {**c.ser(a), "phase": phase_of(a), "applied": id(a) in applied}
                    for a in acts
                ],
            }
        )
    return rows


def sample_points(n_calls):
    if n_calls <= SAMPLES:
        return list(range(n_calls))
    return sorted({round(k * (n_calls - 1) / (SAMPLES - 1)) for k in range(SAMPLES)})


def variants(template, blocks, snap):
    """Same world, other arguments: every call's output recorded in full."""
    out = []
    w, inv0 = snap["world_obj"], snap["inv_obj"]
    base_kw = dict(snap["kwargs"])

    def call(label, inv, **over):
        kw = {**base_kw, **over}
        scaf = copy.copy(snap["scaf_obj"])
        skip = copy.copy(snap["skip_obj"])
        acts = bp.next_actions(template, w, blocks, dict(inv), scaffolds=scaf, skipped=skip, **kw)
        out.append(
            {
                "label": label,
                "inventory": dict(inv),
                "kwargs": c.ser({k: v for k, v in kw.items()}),
                "scaffolds_before": c.ser(snap["scaf_obj"]),
                "skipped": c.ser(snap["skip_obj"]),
                "output": c.ser(acts),
                "scaffolds_after": c.ser(scaf),
            }
        )

    call("limit8", inv0, limit=8)
    call("order_storeys", inv0, order="storeys")
    call("no_focus", inv0, focus=None)
    call("no_near", inv0, near=None, focus=None)
    call("fetch_first", inv0, fetch_first=True)
    # a third of the placeable items missing, seeded by the call index
    rnd = rng("order-lowinv-v1", template.name, snap["kwargs"].get("near"), len(w.cells))
    items = sorted(i for i in inv0 if i not in (bp.SCAFFOLD_ITEMS) and not i.endswith(("_axe", "_shovel", "_hoe", "_pickaxe")))
    short = {i: inv0[i] for i in inv0}
    dropped = rnd.sample(items, max(1, len(items) // 3)) if items else []
    for i in dropped:
        short[i] = 0
    call("short_inventory", short, limit=32)
    call("short_inventory_fetch_first", short, limit=32, fetch_first=True)
    call("no_tools", {i: n for i, n in inv0.items() if not i.endswith(("_axe", "_shovel", "_hoe", "_pickaxe"))})
    return out, dropped


def gate_cases(per_fixture):
    """200 seeded (cell, world) pairs: the 26 cells around the cell, drawn from the sim
    worlds (flat ground + what was placed) and then mutated."""
    names = sorted(per_fixture)
    rows = []
    for k in range(GATE_CASES):
        name = names[k % len(names)]
        template, blocks, snaps = per_fixture[name]
        seed = f"gate-v1|{k}"
        rnd = rng(seed)
        idx = rnd.choice(sorted(snaps))
        world = snaps[idx]["world_obj"]
        cells = list(template.cells)
        if rnd.random() < 0.85:
            cells = [p for p in cells if template.cells[p] != "minecraft:air"] or cells
        pos = rnd.choice(cells)
        state = template.cells[pos]
        if rnd.random() < 0.15:
            state = rnd.choice(sorted(set(template.cells.values())) + GATE_EXTRA_STATES)
        win = {}
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for dz in (-1, 0, 1):
                    p = (pos[0] + dx, pos[1] + dy, pos[2] + dz)
                    s = world(*p)
                    r = rnd.random()
                    if (dx, dy, dz) != (0, 0, 0):
                        if r < 0.02:
                            s = None
                        elif r < 0.06:
                            s = "minecraft:water"
                        elif r < 0.20:
                            s = "minecraft:air"
                        elif r < 0.30:
                            s = rnd.choice(sorted(set(template.cells.values())))
                    win[p] = s
        got = bp._gate(pos, state, c.at(win), blocks)
        rows.append(
            {
                "seed": seed,
                "fixture": name,
                "from_sim_call": idx,
                "pos": c.pos(pos),
                "state": state,
                "world_cells": c.world_cells(win),
                "result": got,
            }
        )
    return rows


def main():
    pack = c.blocks_pack().blocks
    facts = trimmed_facts(pack)
    write("blocks", "block_facts", {
        "source": "knowledge/26.3-446ec6bbd497/blocks.json via companion_jobs.load_vanilla_pack().blocks; only the keys the planner reads",
        "blocks": facts,
    }, depth=2)
    per_fixture = {}
    for path in FIXTURES:
        name = fixture_name(path)
        build = load_build(path)
        origin = (-21, 64, 58) if name == "house-large" else (0, 64, 0)
        template = Template.from_build(build, origin, 0, False)
        doc = {
            "function": "mclab.build_order_sim.simulate(template, blocks, max_batches=20000, **plan) driving "
            "mclab.build_plan.next_actions(template, world, blocks, inventory, limit=32, scaffolds, skipped, near=body, focus=last, **plan)",
            "fixture": path.name,
            "fixture_sha256": sha256(path),
            "origin": list(origin),
            "block_facts": "golden/blocks/block_facts.json",
            "oracle": "flat ground (dirt at and below origin_y-1), every item x100000, tools x1, body starts at origin-3,0,-3",
        }
        for tag, plan in (("zones", {}), ("storeys", {"order": "storeys"})):
            # pass 1 with the full pack: count calls; pass 2 with the trimmed facts: record
            rec0, res0 = run(template, pack, [], **plan)
            idxs = sample_points(rec0.calls)
            rec, res = run(template, facts, idxs, **plan)
            assert rec.digest.hexdigest() == rec0.digest.hexdigest(), "trimmed facts changed the output"
            assert rec.calls == rec0.calls
            doc[f"sequence_{tag}"] = {
                "plan_kwargs": plan,
                "summary": res.summary(),
                "calls": rec.calls,
                "placements_in_order": c.ser(res.placements),
                "batches": seq_rows(rec),
            }
            snaps = rec.snaps
            if tag == "zones":
                per_fixture[name] = (template, facts, snaps)
            pts = []
            for idx in idxs:
                s = snaps[idx]
                vs, dropped = variants(template, facts, s)
                pts.append(
                    {
                        "call": idx,
                        "input": {
                            "world": s["world"],
                            "inventory": s["inventory"],
                            "scaffolds": c.ser(s["scaffolds_before"]),
                            "skipped": c.ser(s["skipped"]),
                            "kwargs": c.ser(s["kwargs"]),
                        },
                        "output": c.ser(s["output"]),
                        "scaffolds_after": c.ser(s["scaffolds_after"]),
                        "variants": vs,
                        "short_inventory_dropped_items": dropped,
                    }
                )
            doc[f"snapshots_{tag}"] = pts
            print(name, tag, "calls", rec.calls, res.summary()["stop"], len(idxs))
        p = write("order", name, doc, depth=2)
        print(" ->", p.name, p.stat().st_size)
    rows = gate_cases(per_fixture)
    from collections import Counter

    print(Counter(r["result"] for r in rows))
    p = write(
        "order",
        "gate_cases",
        {
            "function": "mclab.build_plan._gate(pos, state, world, blocks) -> str | None",
            "block_facts": "golden/blocks/block_facts.json",
            "note": "world is a dict window (3x3x3 around pos); cells not listed read as unknown (null)",
            "cases": rows,
        },
        depth=2,
    )
    print(p.name, p.stat().st_size)


main()
