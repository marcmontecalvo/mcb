"""Prepare a lab arena, run the mod's build job, and save replayable evidence.

The mod plans and builds (mcb-core ``building``, job kind ``build``); this script
stocks the chests, runs the job phase by phase (site, structure, details), saves a
checkpoint after each and publishes the site_ready and structure_done stages.
"""

import argparse
import hashlib
import json
import math
import os
import sys
import time
from collections import Counter
from functools import partial
from pathlib import Path

from live_common import digest_on_exit, finish, kit, record_crash, results_folder

from mclab import build_checkpoint as ck
from mclab import (
    build_lab,
    build_plan,
    build_supply,
    jobs_client,
    multi_build,
    multi_build_session,
    run_digest,
)
from mclab.build_debug import place_preview, preview_cells
from mclab.build_disturb import Disturber
from mclab.companion_body import (
    companion_world,
    end_session,
    open_bridge,
    run_switch,
    start_session,
)
from mclab.companion_progress import Progress
from mclab.knowledge import item_stack, load_vanilla_pack
from mclab.paths import ROOT
from mclab.recorder import exclusive_arena
from mclab.run_config import policies
from mclab.run_config_cli import invocation, parse_run
from mclab.run_launch import launch_record, record_outcome
from mclab.run_launch import record_effective_run as record_run
from mclab.schematic import materials_of

STAGE_LIBRARY = ROOT / "results" / "stages"
OFFSETS = [(-2 - x, 0, -z) for z in range(4) for x in range(2)]
# what the build works with, not its materials: the body carries both scaffolding
# stacks; a shulker box stacks to 1, so these take four slots of the first chest
BIN_TOOLS = [{"item": "minecraft:scaffolding", "count": 64}] * 2 + [
    {"item": "minecraft:shulker_box", "count": 2}
]
# without any scaffolding: what to pillar up on instead
BIN_DIRT = [{"item": "minecraft:dirt", "count": 64}]
CARRIED_FOOD = {"item": "minecraft:cooked_beef", "count": 16}
# how far the lab kit's clear reaches from the start (LabKit.MAX_RADIUS, MAX_HEIGHT)
KIT_CLEAR_RADIUS, KIT_CLEAR_HEIGHT = 24, 16
CLEAR_HEADROOM = 2  # a body standing on the roof: its feet and head cells


def arena_clear(template, margin: int, start) -> list[int]:
    """The lab kit's clear box [dx, dy, dz] round ``start`` on the flat lab world,
    which nothing restores between runs: the site (footprint and margin) and every
    chest cell, from the ground up to a body standing on the roof. The kit makes
    the floor under the box solid and the box air, so the run starts on the clean
    ground a fresh natural world would give it. A site past the kit's reach is
    refused: run it on a natural seed."""
    site = build_plan.site_area(template, margin)
    sx, sy, sz = start
    xs = [site.x0 - sx, site.x1 - sx, *(ox for ox, _, _ in OFFSETS)]
    zs = [site.z0 - sz, site.z1 - sz, *(oz for _, _, oz in OFFSETS)]
    box = [max(map(abs, xs)), site.top_y - sy + CLEAR_HEADROOM, max(map(abs, zs))]
    dx, dy, dz = box
    if max(dx, dz) > KIT_CLEAR_RADIUS or dy > KIT_CLEAR_HEIGHT:
        raise ValueError(
            f"the flat-world clear {box} is past the lab kit's reach "
            f"({KIT_CLEAR_RADIUS} out, {KIT_CLEAR_HEIGHT} up): "
            "build this site on a natural world with --seed"
        )
    return box


def stands_at_start(position, start) -> None:
    """The chests are laid out round the body and named to the job from ``start``: with
    the start inside the ground the body stands on top of it, and the job looks for
    every chest one block too low and gathers the whole house instead."""
    here = [math.floor(v) for v in position]
    if here != list(start):
        raise RuntimeError(
            f"The start {list(start)} is not on the ground here: the body is at {here}"
        )


def tool_stacks() -> list[dict]:
    """A stocked or --supply body's inventory: iron tools and some food."""
    return build_supply.supply_tool_stacks() + [CARRIED_FOOD]


def supply_bins(stock: dict[str, int], knowledge, *, reserved=4) -> list[list[dict]]:
    chunks = []
    for item, total in sorted(stock.items()):
        size = item_stack(knowledge.items, item)
        chunks.extend(
            {"item": item, "count": min(size, total - start)}
            for start in range(0, total, size)
        )
    bins, used = [], 0
    for cap in (27 - reserved, *([27] * (len(OFFSETS) - 1))):
        bins.append(chunks[used : used + cap])
        used += cap
        if used >= len(chunks):
            return bins
    raise ValueError(f"The supply fixture needs more than {used} slots")


def kit_stock(
    bridge,
    args,
    build,
    knowledge,
    *,
    clear: list[int] | None = None,
    spare: dict[str, int] | None = None,
):
    """Kit the body and lay out the chests west and north of the start (the house
    stands east and south of it). Returns the chest cells and the kitted tools.

    --empty: empty hands; one chest holds the scaffolding and the shulker boxes and
    the job gathers every material. --creative: empty hands and no chests at all.
    --supply: tools in hand and the chests hold what the mod's planner says the
    build takes (the coal consumers are crafted from the --coal form). Otherwise the
    bill of materials is stocked. ``clear`` (the flat world's ``arena_clear``) is
    wiped first, in the same kit, round the start: the kit sends the body home to it
    first, as it may have fallen into what the last run left there."""
    if args.creative:  # it takes nothing from chests and clears its own site
        kit(bridge, inventory=[])
        return [], []
    fields = {}
    if clear is not None:
        fields = {"clear": clear, "at": list(args.start), "home": True}
    if args.empty:
        kit(
            bridge,
            inventory=[],
            place=[
                {
                    "offset": OFFSETS[0],
                    "state": "minecraft:chest[facing=east]",
                    "contents": BIN_TOOLS,
                }
            ],
            **fields,
        )
        chest = [v + d for v, d in zip(args.start, OFFSETS[0], strict=True)]
        return [chest], []
    if args.supply:
        planner = partial(jobs_client.gather_plan, bridge)
        stock = build_supply.supply_contents(build, knowledge, args.coal, planner)
    else:
        stock = materials_of(build, knowledge)
    stock = dict(Counter(stock) + Counter(spare or {}))
    if args.animals:
        kinds = {a["entity"].removeprefix("minecraft:") for a in grazing(build)}
        for food in {FEED[k] for k in kinds if k in FEED}:
            stock[f"minecraft:{food}"] = stock.get(f"minecraft:{food}", 0) + 8
    tools = tool_stacks()
    if args.scaffolding:
        tools.append({"item": "minecraft:scaffolding", "count": args.scaffolding})
    special = {None: BIN_TOOLS, 0: BIN_DIRT}.get(args.scaffolding, [])
    bins = supply_bins(stock, knowledge, reserved=4 if special else 0)
    chests, place = [], []
    for i, items in enumerate(bins):
        offset = OFFSETS[i]
        chests.append(
            [value + delta for value, delta in zip(args.start, offset, strict=True)]
        )
        place.append(
            {
                "offset": offset,
                "state": "minecraft:chest[facing=east]"
                if i % 2 == 0
                else "minecraft:barrel[facing=east]",
                "contents": (special if i == 0 else []) + items,
            }
        )
    kit(bridge, inventory=tools, place=place, **fields)
    if args.animals:
        # awake: they walk about, and have to be found, led and bred
        kit(bridge, summon=grazing(build))
    return chests, tools


# what the lab puts out for a build with animals, and their food
FEED = {"cow": "wheat", "sheep": "wheat", "chicken": "wheat_seeds", "pig": "carrot"}
LED = {*FEED, "horse", "wolf", "bee", "goat", "rabbit"}


def grazing(build: dict) -> list[dict]:
    """Kit summons: up to two of each kind the build has that comes on a lead."""
    kinds = Counter(
        e["type"].removeprefix("minecraft:")
        for e in build.get("entities", [])
        if e.get("alive")
    )
    out = []
    for kind, count in sorted(kinds.items()):
        for _ in range(min(count, 2) if kind in LED else 0):
            n = len(out)
            offset = [-6 - 3 * (n % 4), 0, 6 + 3 * (n // 4)]
            if kind == "wolf":  # at the other side of the farm, or it hunts the sheep
                offset = [17, 0, -12]
            out.append({"entity": f"minecraft:{kind}", "offset": offset, "awake": True})
    return out


def stage_arg(name: str) -> str:
    if not ck.is_stage(name):
        raise argparse.ArgumentTypeError("Use site_ready or structure_done")
    return name


def until_arg(name: str) -> str:
    if name not in ck.UNTIL_STAGE:
        raise argparse.ArgumentTypeError("Use site or structure")
    return name


def _sha256(path: Path) -> str:
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def whole_build_key(build: Path, start, seed) -> str:
    return run_digest.build_key(
        {"job": "build", "build": str(build), "start": list(start), "seed": seed},
        segment=False,
    )


def stage_start(build: Path, start, seed, stage: str, library: Path = STAGE_LIBRARY):
    path = ck.find_stage(whole_build_key(build, start, seed), stage, library)
    data = ck.load(path)
    ck.check_build(data, _sha256(build))
    return path, data


def hold(bridge, folder, progress, stage):
    stop = folder / "STOP"
    stop.unlink(missing_ok=True)
    progress.write(stage=stage)
    label = "INSPECT" if stage == "inspection" else "STAGED"
    print(f"{label} {folder}", flush=True)
    while not stop.exists():
        bridge.state()
        time.sleep(2)


def read_resume(args, config, parser):
    run = config["run"]
    args.start, args.seed, args.rotation = run["start"], run["seed"], run["rotation"]
    args.build = ROOT / run["build"]
    if args.start is None or run["origin"] is None:
        parser.error("--start is required without --resume")
    origin = tuple(run["origin"])
    data = None
    if args.resume:
        data = ck.load(args.resume)
        identity = (
            data["start"],
            data["seed"],
            data["rotation"],
            tuple(data["origin"]),
            (ROOT / data["build"]).resolve(),
        )
        if identity != (
            args.start,
            args.seed,
            args.rotation,
            origin,
            args.build.resolve(),
        ):
            parser.error(
                "The checkpoint changed after launch configuration was resolved"
            )
        ck.check_build(data, _sha256(args.build))
    elif args.start_from:
        _, data = stage_start(args.build, args.start, args.seed, args.start_from)
        if tuple(data["origin"]) != origin or data["rotation"] != args.rotation:
            parser.error("The saved stage has a different origin or rotation")
    if data and not args.stage and len(data.get("crew_inventories", [])) >= args.bots:
        parser.error(
            "This checkpoint needs at least as many bots as the run that saved it"
        )
    return origin, data


def spawn_crew(bridge, body, config, args, folder, template, chests, tools, resumed):
    if args.bots == 1:
        return []
    first = multi_build.Bot(1, bridge, body, folder, name=bridge.body_name)
    start = body.position()
    inventories = iter(resumed.get("crew_inventories", []) if resumed else [])

    def give(name, defaults):
        inventory = next(inventories, None)
        kit(
            bridge,
            player=name,
            inventory=defaults
            if inventory is None
            else multi_build.all_stacks(inventory),
        )

    return multi_build_session.spawn_extras(
        first,
        args.bots,
        folder=folder,
        start=start,
        reserved={(x, z) for x, _, z in chests}
        | multi_build.footprint_columns(template, args.margin),
        is_standable=multi_build.live_standable(bridge, start),
        tools=tools,
        give=give,
        join=lambda k, f, cell: multi_build_session.join_session(
            k, f, cell, policy=policies(config)
        ),
    )


def save_preview(bridge, body, folder, template, args):
    if args.preview:
        width = (
            max(c[0] for c in template.cells) - min(c[0] for c in template.cells) + 1
        )
        offset = args.preview_offset or [width + 5, 0, 0]
        placed = place_preview(
            preview_cells(template, offset),
            body.position(),
            lambda **f: kit(bridge, **f),
        )
        ck.save(
            folder / "preview.json",
            {"offset": offset, "cells": placed, "diagnostic_only": True},
        )


def drive(
    bridge,
    bodies,
    body_ids,
    folder,
    progress,
    args,
    origin,
    schematic,
    template,
    chests,
    resumed,
    *,
    setup_s: float | None = None,
    runs: dict | None = None,
    timings: dict | None = None,
    meddler: Disturber | None = None,
):
    runs = {} if runs is None else runs
    timings = {} if timings is None else timings
    rows = []
    region = ck.site_box(template, args.margin)
    metadata = {
        "seed": args.seed,
        "start": args.start,
        "build": os.path.relpath(args.build, ROOT),
        "build_sha256": _sha256(args.build),
        "origin": origin,
        "rotation": args.rotation,
        "source": {
            "run": folder.name,
            **json.loads((folder / "provenance.json").read_text(encoding="utf-8")).get(
                "git", {}
            ),
        },
    }
    payload = {
        "template": schematic,
        "origin": origin,
        "rotation": args.rotation,
        "margin": args.margin,
        "supply_chests": chests,
        "scaffolds": sorted(ck.scaffolds_of(resumed)) if resumed else [],
        "furnaces": ck.furnaces_of(resumed) if resumed else [],
    }
    if resumed and resumed.get("crafting_table"):
        payload["crafting_table"] = resumed["crafting_table"]
    deadline = time.monotonic() + args.max_minutes * 60 if args.max_minutes else None
    if args.creative:
        kind, phases = "creative_build", (build_lab.CREATIVE,)
    else:
        kind, phases = "build", build_lab.phases(resumed, args.until)
    for phase in phases:
        job_id = build_lab.job_id(bridge, phase)
        started = time.monotonic()
        jobs_client.start_job(bridge, job_id, kind, body_ids, phase=phase, **payload)
        try:
            result = build_lab.watch(
                bridge, job_id, progress, deadline=deadline, meddle=meddler
            )
        except BaseException:
            try:
                jobs_client.cancel_job(bridge, job_id, "driver_cancelled")
            except jobs_client.JobError:
                pass  # the job may have ended before the cancel arrived
            raise
        timings[phase] = time.monotonic() - started
        runs[phase] = result
        state = result["state"]
        ck.save(
            folder / "build.json",
            build_lab.report(runs, timings, sys.argv[1:], setup_s=setup_s),
        )
        passed = build_lab.passed(phase, result)
        if meddler is not None:
            ck.save(folder / "disturbed.json", {"edits": meddler.log})
        rows.append(
            {
                "case": f"{phase} job",
                "pass": passed,
                "detail": state.get("stop") or state.get("error", result["status"]),
            }
        )
        stage = build_lab.STAGES.get(phase) if passed else None
        data = build_lab.checkpoint(
            bridge, bodies, chests, region, metadata, state, stage=stage
        )
        ck.save(folder / "checkpoints" / f"{stage or 'final'}.json", data)
        if stage and args.bots == 1 and not args.resume:
            key = whole_build_key(args.build, args.start, args.seed)
            ck.save(ck.stage_path(key, stage, STAGE_LIBRARY), data)
        if not passed:
            break
        payload["scaffolds"] = data["scaffolds"]
        payload["furnaces"] = data.get("furnaces", [])
        if data["crafting_table"]:
            payload["crafting_table"] = data["crafting_table"]
    return rows


def run(args, config, parser):
    origin, resumed = read_resume(args, config, parser)
    schematic = json.loads(args.build.read_text(encoding="utf-8"))
    template = build_plan.Template.from_build(schematic, origin, args.rotation)
    ground = None
    if args.seed is None and not resumed and not args.creative:
        try:  # refused before the arena is touched
            ground = arena_clear(template, args.margin, args.start)
        except ValueError as error:
            parser.error(str(error))
    # the run's identity is on disk before anything that can fail loads
    folder = results_folder()
    folder.mkdir(parents=True, exist_ok=True)
    record_run(folder, config, invocation=invocation())
    progress = Progress(folder, job="build")
    progress.write(stage="starting")
    knowledge = load_vanilla_pack()
    rows = []
    runs, timings = {}, {}
    setup_s = None
    setup_started = time.monotonic()
    teardown_started = None
    with exclusive_arena():
        try:
            with companion_world(args.seed):
                bridge = open_bridge(folder)
                body = None
                extras = []
                bodies = []
                meddler = None
                if args.disturb is not None:
                    meddler = Disturber(
                        template,
                        args.disturb,
                        partial(kit, bridge),
                        lambda: [each.position() for each in bodies],
                    )
                try:
                    body = start_session(
                        bridge,
                        args.start,
                        awareness=policies(config)["awareness"],
                        markers=run_switch(folder, on=args.show_markers),
                    )
                    if args.seed is not None and not args.creative:
                        stands_at_start(body.position(), args.start)
                    if resumed:
                        ck.restore(
                            resumed,
                            body.position(),
                            lambda **f: kit(bridge, **f),
                            stack=lambda i: item_stack(knowledge.items, i),
                        )
                        chests = ck.chests_of(resumed)
                        tools = tool_stacks()
                        rows.append(
                            {
                                "case": "restored",
                                "pass": True,
                                "detail": f"{len(resumed['cells'])} cells",
                            }
                        )
                    else:
                        # a natural seed is a fresh snapshot copy; the flat world is not
                        chests, tools = kit_stock(
                            bridge,
                            args,
                            schematic,
                            knowledge,
                            clear=ground,
                            spare=meddler.spare() if meddler else None,
                        )
                    if args.stage:
                        save_preview(bridge, body, folder, template, args)
                        hold(bridge, folder, progress, "staged")
                        rows.append(
                            {
                                "case": "staged",
                                "pass": True,
                                "detail": "checkpoint restored",
                            }
                        )
                    else:
                        extras = spawn_crew(
                            bridge,
                            body,
                            config,
                            args,
                            folder,
                            template,
                            chests,
                            tools,
                            resumed,
                        )
                        if args.creative:
                            # a spawn and a kit both leave a body in survival: the
                            # crew is made creative last, before the job starts
                            # only the first bridge reaches the lab: the others
                            # are named as the player
                            kit(bridge, gamemode="creative")
                            for extra in extras:
                                kit(bridge, player=extra.name, gamemode="creative")
                        bodies[:] = [body, *(extra.body for extra in extras)]
                        ids = [
                            bridge.body_id,
                            *(extra.bridge.body_id for extra in extras),
                        ]
                        bridges = [bridge, *(extra.bridge for extra in extras)]
                        setup_s = time.monotonic() - setup_started
                        # idle_gaps judges standstills between these two records:
                        # the kit and the crew's spawn are the lab's, not the job's
                        for each in bridges:
                            each.record("job_started", {"job": "build"})
                        rows.extend(
                            drive(
                                bridge,
                                bodies,
                                ids,
                                folder,
                                progress,
                                args,
                                origin,
                                schematic,
                                template,
                                chests,
                                resumed,
                                setup_s=setup_s,
                                runs=runs,
                                timings=timings,
                                meddler=meddler,
                            )
                        )
                        for each in bridges:
                            each.record("job_finished", {"job": "build"})
                        save_preview(bridge, body, folder, template, args)
                        if args.inspect:
                            hold(bridge, folder, progress, "inspection")
                except Exception as error:  # noqa: BLE001 - persist the driver error with the run
                    record_crash(folder, rows, error)
                finally:
                    teardown_started = time.monotonic()
                    try:
                        try:
                            # the arena is wiped after the run:
                            # the house built here is not kept
                            build_lab.release(bridge)
                        finally:
                            multi_build_session.close_extras(extras)
                    finally:
                        try:
                            if body is not None:
                                end_session(bridge)
                        finally:
                            bridge.close()
        finally:
            if runs:
                teardown_s = (
                    time.monotonic() - teardown_started
                    if teardown_started is not None
                    else None
                )
                ck.save(
                    folder / "build.json",
                    build_lab.report(
                        runs,
                        timings,
                        sys.argv[1:],
                        setup_s=setup_s,
                        teardown_s=teardown_s,
                    ),
                )
    return finish(folder, rows, "run-build")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--start", nargs=3, type=int)
    parser.add_argument("--seed", type=int)
    parser.add_argument("--build", type=Path)
    parser.add_argument("--dx", type=int)
    parser.add_argument("--dz", type=int)
    parser.add_argument("--rotation", type=int)
    parser.add_argument("--margin", type=int)
    parser.add_argument("--resume", type=Path)
    parser.add_argument("--from", dest="start_from", type=stage_arg)
    parser.add_argument("--until", type=until_arg)
    parser.add_argument(
        "--stage", action="store_true", help="restore a checkpoint and hold the arena"
    )
    parser.add_argument(
        "--inspect", action="store_true", help="keep the attempt available in-game"
    )
    parser.add_argument(
        "--bots", type=int, help="bodies assigned to the same build job"
    )
    parser.add_argument("--max-minutes", type=float)
    parser.add_argument(
        "--supply",
        action="store_true",
        help="use natural terrain and stock crafting ingredients",
    )
    parser.add_argument(
        "--coal",
        choices=tuple(build_supply.COAL_FORMS),
        help="with --supply: the coal form the chests hold (ore is smelted first)",
    )
    parser.add_argument(
        "--empty",
        action="store_true",
        help="start with empty hands and gather every material",
    )
    parser.add_argument(
        "--creative",
        action="store_true",
        help="every body builds in creative mode (flies, free blocks, instant breaks)",
    )
    parser.add_argument(
        "--animals",
        action="store_true",
        help="the kinds of animals the build has graze round the start, two of each"
        " at most, and the chests hold food to breed more from",
    )
    parser.add_argument(
        "--scaffolding",
        type=int,
        help="scaffolding each body starts with, instead of the stacks in the first "
        "chest; 0: none at all, but a stack of dirt there",
    )
    parser.add_argument(
        "--show-markers",
        action=argparse.BooleanOptionalAction,
        help="in-game markers: a green ring at each body's stance, a yellow outline "
        "round its work block; create or delete <run folder>/MARKERS to flip them",
    )
    parser.add_argument(
        "--disturb",
        type=int,
        metavar="SEED",
        help="while the crew builds, a script breaks, replaces and adds blocks as a "
        "careless person would; the build must still end with every block right",
    )
    parser.add_argument("--preview", action="store_true")
    parser.add_argument("--preview-offset", nargs=3, type=int)
    args, config = parse_run(parser, "build")
    with digest_on_exit(), launch_record(config):
        result = run(args, config, parser)
        record_outcome(result)
        return result


if __name__ == "__main__":
    sys.exit(main())
