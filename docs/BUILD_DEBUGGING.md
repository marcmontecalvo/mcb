# Inspecting a build

`scripts/run-build.py` now supports a reference copy and a failure walkthrough.
These are operator aids in the development lab; the companion cannot kit blocks.

For a new run, append `--preview --inspect` to the existing build command.
After construction ends, the lab places the reference copy beside the attempt
and keeps the session open. Join `127.0.0.1:25575` to inspect it. A file named
`STOP` in the printed results folder finishes and restores the lab world; the agent
creates it when you say you are done looking.
Interrupting the script also unwinds its normal cleanup.

For an existing failed run, use its saved checkpoint to skip gathering:

```powershell
uv run --locked python scripts/run-build.py --resume results/companion/<run>/checkpoints/final.json --stage --preview
```

`--stage` restores the attempt and waits for `STOP` without running construction.
Omit `--stage` to retry construction; add `--inspect` to hold the result afterward.

The default reference displacement is the rotated template's X width plus five
blocks. `--preview-offset X Y Z` supplies a different displacement relative to
the attempt's origin. Overlap with template cells or the body is rejected.
Every template cell, including explicit air, is copied in batches of 64.
The preview uses exact states without normal placement checks or neighbour
updates, like checkpoint restore: it is a target reference, not proof that the
builder can construct it. It may replace terrain at the reference location.
Normal runs place it after the job so gathering cannot mine its materials.
`preview.json` records the offset and labels it diagnostic-only.

After each phase, the results folder holds:

- `build.json` (`build_lab.report`): the job's stop and `stall_reason`, seconds and
  ticks per phase, the final diff (`wrong`, `missing`, `unknown` cells), the material
  `shortfall`, the long stops, failures by reason, and per-body counters (placed,
  broken, walk and idle ticks, fetches, stalls).
- `checkpoints/site_ready.json`, `checkpoints/structure_done.json` when a phase passes,
  or `checkpoints/final.json` when it fails. Resuming from `final.json` reruns the
  phase it stopped in.
- The run's `events.sqlite3` (query it, never read it whole: skill `mcb-log-query`).

Without `--inspect`, a seeded run restores the original lab world when it exits;
use checkpoint staging to inspect that attempt later. A crash writes `error.txt`
and a failing summary row.

## Site preparation (`--margin`)

The `site` phase of the Java build job (`mcb-core/building`, `SiteTasks`, `site.*`)
prepares the template's footprint after rotation and mirroring, plus `--margin` blocks
on every horizontal side. The default is 1, and 0 prepares the footprint only. The margin
must be a whole number of blocks ≥ 0 (`build_plan.site_area` refuses anything else).
Finished ground is the row under the template's lowest layer.

The work is shared out among the bodies in a fixed order, read from the live world:

1. Trees, each felled whole by one body.
2. Cuts: ground, plants and stumps above the finished level, the low leaves that roof a
   hole, and the pond plants in fill columns.
3. Fills: dirt first, then cobblestone or stone, lowest first, a hole's rim before its
   middle. At most `MAX_FILL_DEPTH = 8` deep.
4. Hill dirt, borrowed from a mound within 10 blocks, only while the stock is short of
   the fills left.
5. The remaining leaves.

Cells the template wants filled and protected cells (supply chests) are left alone.

```
uv run --locked python scripts/run-build.py --build <build.json> --margin 2 ... [--until site]
```

`--until site` stops after the site phase and saves `checkpoints/site_ready.json`.
The battery's `site-fill` check runs exactly that. The phase ends with milestone
`site_ready`, or with `site_blocked` / `site_unknown` (cells that stay wrong, or that
were never loaded). It never counts either as success.

## Stall rule

Each worker runs `StallWatch` (`mcb-core/base`). A working op that makes no progress
for 5 s is a stall: no success, feet moved < 0.75 blocks. The worker ends stalled after
any of these:

- 30 s without moving;
- 4 failed walks in a row from one spot;
- 3 stalls in a row on the same op and target.

A body with no food that two food sources could not feed ends the job with `no_food`
instead (RISK_AND_DAMAGE.md).

A walk is one Java `goto`. The navigator ends it on its own clocks: `stuck` after 200
ticks without any progress, `no_progress` after 1200 without gain. Its `goto_failed`
outcome names the reason, the end position, the replans and what the walk placed and
broke. `scripts/analysis/idle_gaps.py` finds a bot that stood still.

## Movement checks on the lab

These are development evidence, not qualification results; each restores the lab world.

- `scripts/check-companion-wading.py`: the unscored natural-pond wading and bank-exit
  regression (evidence under `results/wading`). Add `--trapped` to walk from the shallow
  shelf at `(-17, 62, 71)` through the tall-seagrass column that trapped run
  `20261111T113743970757Z`, then back to the bank.
- `scripts/check-goto.py --only hill_water` swims a 3-wide pool in a disposable fixture.
- `scripts/check-companion-scaffold.py`: places a three-block scaffolding column, climbs
  it, and must arrive standing on the top platform. It also starts an off-centre body
  just outside a two-block goal radius whose rounded cell centre is already inside it.

Swimming is always on. The motor and planner admit known, collision-free source water
with seagrass; flowing water, solid waterlogged blocks and hazards stay excluded. Final
swimming waypoints must reach within 0.25 blocks of the requested height. The one-block
bobbing allowance applies only to intermediate waypoints. In shallow water the motor
advances waypoints when the feet match the supported height, even when buoyancy has
unset `onGround`.

An open trapdoor can leave a clear stance centre while its panel blocks the approach.
The planner checks the motor's swept-hitbox rule for land edges with partial collision
geometry, so it picks an unobstructed approach.
