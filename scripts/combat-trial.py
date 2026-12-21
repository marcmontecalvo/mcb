"""Combat trials on the PLAY server: each weapon against each mob, measured.

Needs the play server and its companion host running
(`uv run --env-file .env --locked mcplay server start`). It talks to the host's
control API only (the scene goes through `POST /trial`, an operator route that is
never an MCP tool), so the mod's request sequence stays the host's.

    uv run --locked python scripts/combat-trial.py --repeat 10
    uv run --locked python scripts/combat-trial.py --weapons sword,bow \
        --mobs zombie,creeper,skeleton*2,zombie*2+skeleton --repeat 5 \
        --baseline results/companion/trials/<earlier>.json
    uv run --locked python scripts/combat-trial.py --weapons spear+sword \
        --arena=-281,77,-37

    uv run --locked python scripts/combat-trial.py --measure wind-lift --repeat 20

--measure wind-lift launches the bot on flat ground by a wind charge at its feet
(standing, jumping and sprint-jumping, --repeat times each) and rewrites
knowledge/measured/wind_lift-26.3.json from the peak heights and the charge cooldown
it saw: the table the mace-opener planner reads. It runs no mob trial.
--measure wind-timing prints how high the jump launch goes for each number of ticks
between the jump and the throw (WindLogic.THROW_AFTER_JUMP is set from it).

Give --arena with "=" when a coordinate is negative (argparse reads "-281" as a flag).
A weapon cell may join several (``spear+sword``: the charge hands over to the sword).
A mob cell is a mob or a group (``zombie*3``, ``zombie*2+skeleton``); a group trial
is a kill once every mob of it is dead. The repeats go round the whole matrix.
Writes results/companion/trials/<UTC stamp>.json: every trial, the per-cell
``summary`` (kill rate, time-to-kill spread, health left, hits, crit rate, flees,
ends, failures; per crew: wins, ttk median and p90, deaths, damage taken) and the
``regressions`` against --baseline. Prints the summary table and `TRIALS <path>` at
the end. Docs: docs/COMPANION_COMBAT_PLAN_2026-11-23.md section 5.

The mob ladder (docs/design/MOB_LADDER_2026-12-18.md section 5): a crew of 1, 2, 4 or
8 bots fights the mob, one cell per crew size, merged into the ladder file
(`mclab ladder` prints it):

    uv run --locked python scripts/combat-trial.py --mobs zombie --kit I \
        --crew 1,2,4,8 --repeat 10

--tactic auto|focus|flank|split (the crew's directive; default focus on the mob),
--ordered (an `attack` order at the mob: needed for warden, guardian, elder_guardian,
ender_dragon and wither, which the guard never engages), --scene, --dimension,
--time, --weather, --difficulty (the staging, applied by the host with the server's own
weather and difficulty commands; difficulty defaults to hard, and a staged rain or
thunder is put back to clear after each cell; the host refuses a scene or dimension it
has not built yet with "scene_not_built_yet"), --bots (the crew's bots by name; the
rest are trial<N>), --kit I|E|<weapon cell> (replaces --weapons), --ladder PATH (default
results/companion/ladder.json, merged when --crew, --kit or --ordered is given),
--stop-after-identical N (a cell that fails the same way N times running ends with
that reason; default 2, 0 turns it off).
"""

import argparse
import json
import os
import subprocess
import sys
from pathlib import Path

from mclab import combat_trial as ct
from mclab.companion_api import ApiClient, ApiUnavailable

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_WEAPONS = "sword,axe,spear,bow"
DEFAULT_MOBS = "zombie,skeleton,creeper,pig"
DEFAULT_LADDER = ROOT / "results" / "companion" / "ladder.json"
IDENTICAL = 2  # the same failure this many times running ends a cell


def _sha() -> str | None:
    try:
        done = subprocess.run(
            ["git", "rev-parse", "--short", "HEAD"], cwd=ROOT, capture_output=True,
            text=True, timeout=10, check=False,
        )  # fmt: skip
    except (OSError, subprocess.SubprocessError):
        return None
    return done.stdout.strip() or None


WIND_TABLE = ROOT / "knowledge" / "measured" / "wind_lift-26.3.json"


def measure(args) -> int:
    """``--measure wind-lift``: the launch table, rewritten from live throws.
    ``--measure wind-timing``: how high each jump-to-throw timing goes, printed only."""
    if args.repeat < 1:
        print("combat-trial: --repeat must be at least 1", file=sys.stderr)
        return 2
    try:
        client = ApiClient.from_runtime()
        client.events(0, wait=0)
    except ApiUnavailable as error:
        print(f"combat-trial: {error}", file=sys.stderr)
        return 2
    try:
        if args.measure == "wind-timing":
            sweep = ct.sweep_wind_timing(client, repeat=args.repeat, echo=print)
            for ticks, row in sweep["timings"].items():
                print(f"throw_after_jump={ticks} {json.dumps(row)}")
            print(f"BEST throw_after_jump={sweep['best']}")
            return 0
        table = ct.measure_wind_lift(
            client, table=WIND_TABLE, repeat=args.repeat, echo=print
        )
    except RuntimeError as error:
        print(f"combat-trial: {error}", file=sys.stderr)
        return 1
    print(json.dumps(table, indent=2))
    print(f"TABLE {WIND_TABLE}")
    return 0


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--weapons", default=DEFAULT_WEAPONS)
    parser.add_argument("--mobs", default=DEFAULT_MOBS)
    parser.add_argument("--timeout", type=float, default=90.0, help="seconds per trial")
    parser.add_argument("--repeat", type=int, default=10, help="times round the matrix")
    parser.add_argument(
        "--baseline", help="an earlier trials file to flag regressions against"
    )
    parser.add_argument("--out", default=str(ROOT / "results" / "companion" / "trials"))
    parser.add_argument(
        "--arena",
        type=ct.parse_arena,
        help="X,Y,Z every trial is fought at (default: where the bot stands at the "
        "start); a bot that drifted more than a few blocks walks back first",
    )
    parser.add_argument(
        "--tier",
        default=ct.DEFAULT_TIER,
        help=f"sword, axe and spear material ({', '.join(ct.WEAPON_TIERS)})",
    )
    parser.add_argument(
        "--armor",
        default=ct.DEFAULT_TIER,
        help=f"armor material ({', '.join(ct.ARMOR_TIERS)})",
    )
    parser.add_argument(
        "--kit", help="the ladder kit: I (iron), E (endgame) or a weapon cell; "
        "replaces --weapons"
    )  # fmt: skip
    parser.add_argument("--crew", help="crew sizes, e.g. 1,2,4,8 (bots of this host)")
    parser.add_argument("--tactic", choices=ct.TACTICS, help="the crew's directive")
    parser.add_argument(
        "--ordered", action="store_true",
        help="send each bot an attack order at the mob (bosses)",
    )  # fmt: skip
    parser.add_argument("--scene", choices=ct.SCENES, help="the scene preset (flat)")
    parser.add_argument("--dimension", choices=ct.DIMENSIONS, default="overworld")
    parser.add_argument("--time", choices=tuple(ct.TIMES), default="noon")
    parser.add_argument("--weather", choices=ct.WEATHERS)
    parser.add_argument(
        "--difficulty", choices=ct.DIFFICULTIES, default=ct.DEFAULT_DIFFICULTY,
        help="the world's difficulty, set before each trial (default hard: the "
        "owner always plays on hard)",
    )  # fmt: skip
    parser.add_argument("--bots", help="the crew's bots by name, comma separated")
    parser.add_argument("--ladder", help=f"the ladder file (default {DEFAULT_LADDER})")
    parser.add_argument(
        "--stop-after-identical", type=int, default=IDENTICAL, metavar="N",
        help="a cell that fails the same way N times running ends with that "
        "reason (0: never)",
    )  # fmt: skip
    parser.add_argument(
        "--measure",
        choices=("wind-lift", "wind-timing"),
        help="measure a game number instead of running the weapon x mob matrix",
    )
    args = parser.parse_args(argv)
    os.environ.setdefault("MCLAB_INSTANCE", "play")  # never the lab
    if args.measure:
        return measure(args)
    weapons = [w for w in (args.kit or args.weapons).split(",") if w]
    mobs = [m for m in args.mobs.split(",") if m]
    gear = {"tier": args.tier, "armor": args.armor}
    for weapon in weapons:
        try:  # refuse an unknown weapon or material before anything runs
            ct.kit(weapon, **gear)
        except ValueError as error:
            parser.error(str(error))
    for mob in mobs:
        ct.scene("fist", mob)
    if args.repeat < 1:
        parser.error("--repeat must be at least 1")
    if args.stop_after_identical < 0:
        parser.error("--stop-after-identical must be 0 or more")
    try:
        crews = ct.parse_crews(args.crew) if args.crew else None
        stage = ct.Stage(
            tactic=args.tactic, ordered=args.ordered, scene=args.scene,
            dimension=args.dimension, time=args.time, weather=args.weather,
            difficulty=args.difficulty,
            bots=tuple(b for b in (args.bots or "").split(",") if b),
        )  # fmt: skip
        stage.validate(mobs)
        for crew in crews or ():
            ct.Stage(crew=crew).validate([])
    except ValueError as error:
        parser.error(str(error))
    if crews is None and args.ordered:
        crews = (1,)  # an order goes to a named bot
    ladder = args.ladder
    if ladder is None and (args.crew or args.kit or args.ordered):
        ladder = DEFAULT_LADDER
    baseline = None
    if args.baseline:
        base = json.loads(Path(args.baseline).read_text(encoding="utf-8"))
        baseline = base.get("summary") or ct.summary(base.get("trials", []))
    try:
        client = ApiClient.from_runtime()
        client.events(0, wait=0)
    except ApiUnavailable as error:
        print(f"combat-trial: {error}", file=sys.stderr)
        return 2
    arena = args.arena or ct.locate(client)
    if arena is None:
        print("combat-trial: the bot's position is unknown; give --arena X,Y,Z",
              file=sys.stderr)  # fmt: skip
        return 2
    print(f"ARENA {arena[0]} {arena[1]} {arena[2]}")
    path = ct.run_matrix(
        client,
        weapons,
        mobs,
        out_dir=args.out,
        timeout=args.timeout,
        echo=print,
        arena=arena,
        repeat=args.repeat,
        baseline=baseline,
        gear=gear,
        stage=stage,
        crews=crews,
        ladder=ladder,
        sha=_sha(),
        stop_after_identical=args.stop_after_identical,
    )
    record = json.loads(path.read_text(encoding="utf-8"))
    print()
    print(ct.summary_table(record["summary"]))
    for r in [*record["regressions"], *record.get("ladder_regressions", ())]:
        print(f"REGRESSION {r['cell']} {r['metric']}: {r['was']} -> {r['now']}")
    if ladder is not None:
        print(f"LADDER {ladder}")
    print(f"TRIALS {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
