# MCB Java migration: architecture and working rules (orchestrator's spec)

Every agent on this migration reads this file first. The orchestrator owns it; do not edit it.
If something here is wrong or blocks you, say so in your report instead of working around it.

## Goal

All bot behaviour lives in the Java mod. Python keeps only: the LLM captain and chat, lab
tooling (server control, run launchers, batteries, digests, pruning, dashboard backend) and
the MCP / HTTP clients. A Python client says "these bots: build this template here" and
watches. Several bots and a human can work on one job at once, all reading the same live
world. Target: three bots build house-large in about a third of the one-bot time
(one bot today: site ~550 s, structure ~1,200 s, details ~560 s). Under 2x is a fault.

When a Java piece replaces Python logic, the Python module and its tests are deleted in the
same wave. No fallbacks, no two copies. A call into removed Python must fail loudly.

## Port the behaviour, not the lines

The Python bot logic is about 34,000 lines (tests are another 33,000). The Java must be much
smaller. Do not translate file by file.

- Drop what only existed because Python could not see the world: per-bot spatial memory of
  nearby blocks, own-edit overlays, planner-map uploads, polling and retry wrappers around
  ops, Python twins of checks the mod already makes, "seen N ticks ago" bookkeeping.
- Drop dead options, superseded strategies, debug and A/B switches, and anything no live
  caller reaches. If a rule's reason is not clear from the code, its tests or the docs, list
  it in your report as "not ported, reason unknown" instead of carrying it over blindly.
- One implementation per idea, in the lowest module that can own it, reused everywhere:
  standing spots and reach, line of sight for placing, claims, the stall rule, item / block
  tables, inventory maths, container knowledge, "walk there then act". If build, site prep,
  gather and combat each need it, it belongs in `base` (or `nav` / `supply`), not in four
  copies. Before writing a helper, search mcb-core for one.
- Tests live apart from production code: each subproject's `src/test/java`, never shipped in
  the mod jar. Shared test equipment (in-memory worlds, scripted bodies, golden loaders,
  assertion helpers) lives once, in the simulator and in `base` test fixtures
  (Gradle `java-test-fixtures`), and every subproject's tests use it.

## Modules

- `mcb-core/` (new): plain Java library, Java 25, NO Minecraft / Fabric / Carpet types on its
  classpath. All decision logic goes here. Tests: JUnit 5, coverage by JaCoCo, 80% line
  minimum per package, aim for 90%. Package root `com.vulpine.mcb.core`; existing pure classes
  moved in from mcb-body keep their package `com.vulpine.mcb.body`.
- `mcb-body/`: the Fabric mod. Depends on mcb-core and ships its classes inside the mod jar.
  Holds only code that must touch Minecraft types: adapters that implement mcb-core ports,
  the HTTP bridge, the tick wiring. `BodyRuntime` is already 1,431 lines: add new classes,
  do not grow it beyond thin delegation.
- `mcb-lab/`: lab mod (kit, reset, scoring). Unchanged unless a wave says so.
- Existing `src/verification/java` main()-style tests stay and stay wired into `check`. New
  tests are JUnit 5.

## Core packages and contracts (`com.vulpine.mcb.core.*`)

Everything is driven by the server tick. No threads, no blocking, no wall-clock time in
logic (ticks only), no randomness without a seed. Deterministic: same inputs, same decisions.

### world
- `record Cell(int x, int y, int z)`.
- `interface WorldView { String state(Cell c); }` returns the canonical blockstate string
  (`minecraft:oak_stairs[facing=east,half=bottom,...]`, properties sorted by name, `minecraft:air`
  for air) or `null` when the cell is not loaded. This is the LIVE world. There is no per-bot
  memory of nearby blocks and no own-edit overlay: every decision re-reads the live cell.
- `interface WorldChanges { void onChange(Cell c, String oldState, String newState); }`: the
  adapter reports every block change in a watched box within one tick, whoever made it (a
  bot, a human, water, gravity).
- `interface WorldFeed { WorldView world(); Watch watch(Box, WorldChanges); }`: one dimension's live
  world with its change feed; what a job is started on.

### item (the one item / block / recipe table)
`GamePack` reads the game's own pack (`knowledge/<version>`, copied into `base`'s resources by its
build; this is why `base` depends on Gson). `ItemFacts`, `BlockFacts`, `Recipe`, `RecipeTable` and
`ItemIds` are views of it. Supply, the simulator and the build unit all read these; no unit keeps a
table of its own. The food values are the one hand-kept table (the pack does not hold them).

### body (port implemented by mcb-body and by the simulator)
`interface Body`: `id()`, `pose()`, `inventory()` (item -> count, free slots), `vitals()` (health,
max health, food, saturation), `busy()`, and actions that each return an `Action` handle polled per
tick (`RUNNING | DONE | FAILED`, `reason()`, `detail()`):
`goTo(Goal, WalkRules)`, `breakBlock(Cell, String tool)`, `placeBlock(Cell, String state)`,
`useBlock(Cell, String item)`, `container(Cell, PEEK|WITHDRAW|DEPOSIT, Map<String,Integer>)`,
`furnace(Cell, FurnaceOrder)` (peek, load, fuel, take), `craft(recipe, times, Cell table)`,
`equip(item)`, `eat(item)`, `cancel()`. One action at a time per body. `goTo(Goal)`,
`breakBlock(Cell)` and `eat()` are the plain forms.
`Goal` = stand on one of a set of cells, stand anywhere near a cell (`Goal.near(cell, radius)`, one
plan to the region), or stand anywhere from which a cell can be reached for breaking / placing /
using, within the caller's reach distance (the body's own reach caps it). Arrival is decided by the
navigator, not the caller.
`WalkRules` = what one walk adds: protected cells, costly cells, doors kept shut, reserved items, no
fall damage. Every ability is on for every walk; nothing in it switches one.

### nav
`Navigator`: goTo fully inside Java. PLAN (RoutePlanner / TerrainPlanner on the live reader)
-> FOLLOW (RouteMotor, StepMotor, GapMotor) -> on `needs_replan` PLAN again -> ARRIVED or
FAILED with a reason. Other bodies and claimed standing cells are planner costs. This replaces
Python `SegmentedController`, `native_driver`, `control_loop`, `terrain_steps`, `gap_jump`.

### job
- `interface Job { id(); kind(); tick(long tick); status(); snapshot(); join(Body); leave(bodyId); cancel(why); }`
- `JobHub`: owns running jobs and the kinds (`register(kind, JobFactory)`; `start(JobRequest, ...)`
  builds the job from its `JobContext`: world, watch, hub), ticks them, and keeps a bounded event
  list and the snapshots of the running and the last `KEEP_FINISHED` jobs. A job that throws ends
  FAILED with `job_error` and the others go on. When a job ends, its watches close and its claims
  are released. A body is in at most one job.
- `ClaimTable`: resource key (cell, standing cell, container, station spot, zone) -> owner +
  expiry tick, listable by kind (`ofKind`). The hub's table is the only one: jobs, supply and
  walks share it. Claims are SHORT (default 100 ticks = the 5 s stall rule), renewed only while
  the owner makes progress, and released on completion. An expired or broken claim never
  blocks anyone. Claims only keep bots off each other's toes; the world decides what is true.
- Stall rule (port of `progress_watch.py`): no progress for 5 s is a stall; a worker ends
  `stalled` after an idle window >= 30 s or repeated stalls at the same cell or op. A stalled
  worker leaves the job; the job continues with the others and ends failed only if nobody can
  progress.

### build
- `Template`: loads build.json (palette + base64 uint16 cells), rotation / mirror transforms.
- `BuildBoard`: template + origin + live status per cell (`DONE`, `PLACE`, `BREAK` wrong block,
  `USE`, `BLOCKED`). Updated incrementally from `WorldChanges`. It is the single shared truth
  for every worker; a block a human places correctly simply turns its cell `DONE`.
- `BuildOrder`: port of `build_plan.next_actions` (gates, support rules, zones, detail and door
  holds) reshaped as a ranked pool of ready tasks. Each worker takes the best unclaimed task
  for it (distance, zone affinity so bots spread out, materials in hand).
- Phases stay as in Python: materials, trees + site, structure, details, cleanup. Milestones
  `site_ready` and `structure_done` are emitted when the board first satisfies them. Work
  inside a phase is parallel.
- `SupplyLedger`: shared knowledge of containers and their contents (every peek / withdraw /
  deposit result updates it), what each bot carries, what the board still needs. Withdrawals
  reserve quantities so two bots do not walk for the same last stack. A failed withdraw
  re-peeks and re-plans; it is never a reason for a bot to quit. Crafting stations are shared
  and their placement spot is claimed.
- Scaffolds are recorded on the board with their owner; any worker may stand on or remove them.
- Foreign blocks: a wrong block in a template cell is corrected; a block outside the template
  is left alone and reported in the snapshot, unless it blocks a rule the site needs.

### sim (in mcb-core main code, used by tests and a bench CLI)
`SimWorld` (map of cell -> state), `SimBody` (implements `Body` with tick costs calibrated
from the one-bot live baseline: walking speed, break ticks per block and tool, place ticks,
container ticks), `SimHuman` (scripted actor that places / breaks blocks without claims).
Purpose: deterministic tests of coordination and a 1-bot vs N-bot speedup number before any
live run.

## Bridge contract for the thin Python client

New admin ops: `job_start {job_id, kind, bodies:[...], ...kind payload}`, `job_join`,
`job_leave`, `job_cancel`, `goto {goal}`; `GET /jobs?id=` returns the snapshot (phase,
done/total, per-body metrics, milestones, failures, foreign blocks). Job events go in the
existing event log with `job_` prefixes. Existing ops stay working until their Python caller
is deleted.

## Working rules for agents

- Work only in `D:\mcb-wt\multi-build`. Never touch `D:\mcb` except to read. `runtime/` is a
  link to `D:\mcb\runtime` and is shared: never delete or rewrite anything in it.
- Do NOT `git commit`, `git stash`, `git reset`, `git checkout -- <file>` or `git clean`. The
  tree holds other uncommitted work. Edit only files in your scope; if a file outside your
  scope is broken, report it.
- Do NOT start, stop or talk to the Minecraft server, and do not run live scripts
  (`run-build.py`, `run-battery.py`, `check-*.py`) unless your brief says so. One live job at a
  time and the orchestrator runs them.
- TDD: write the test, watch it fail, implement. Report the test and coverage numbers you saw.
- Java: `$env:JAVA_HOME` = the jdk under `runtime/toolchains/jdk`, `$env:GRADLE_USER_HOME` =
  `runtime/gradle-cache` (see `scripts/build-mod.ps1`). Python: `uv run --locked ...` from the
  repo root; tests `uv run --locked pytest -q <path>`; lint `uv run --locked ruff check <path>`.
- Shell output: counts and tails, not full logs. A shell hook (`rtk`) may compress command
  output; if output looks cut, rerun once as `rtk proxy <cmd>`.
- Comments explain why, not what. No fallbacks to old behaviour, no "temporary" compatibility
  shims, no failure limits or bans that hide a planner or body fault: fix the cause.
- Plain names. Keep classes under about 400 lines; split by responsibility.
- Final report: what you built (files), test and coverage results as observed, what you did
  not finish, and every place you deviated from this spec, each marked verified or inferred.
  Under 400 words unless the brief says otherwise.

## State of the tree (wave 1 start)

`mcb-core/` exists and is green. Read `mcb-core/README.md` for the module map and commands.
Subprojects and dependencies: `base` (Gson only, the server's copy); `route` (moved pure route
classes, package `com.vulpine.mcb.body`; the public ones are in its `API.md`); `reach` (base, route's
public `RouteGeometry`); `nav` (base, route, reach); `supply` (base, reach); `building` (base, reach,
supply; the folder is `building`, the package is `com.vulpine.mcb.core.build`); `sim` (base, reach). Every subproject's tests may use `sim` and the
`base` test fixtures (`MemoryWorld`, `ScriptedBody`, `Golden`).
Test one unit: `mcb-core/gradlew.bat -p mcb-core :<unit>:check` (JAVA_HOME and GRADLE_USER_HOME
as in `scripts/build-mod.ps1`). Coverage gate: 80% lines per package, in `check`.

`base` has: `world` (Cell, Box, BlockState, Drop with `ticksLeft`, DropView with `despawnTicks`, WorldView, WorldChanges, WorldFeed), `body` (Body, Action,
ActionHandle including `failOthers`, Goal with `Reach(target, purpose, state, avoid, distance)`, `Near(centre, radius,
height)` and `StandOn`, WalkRules, Vitals, FurnaceOrder, FurnaceState, Pose, Inventory), `job` (Job,
JobHub, JobFactory, JobRequest, JobContext, JobPayload, JobEvent, JobStatus, ClaimTable, ClaimKey,
StallWatch, Task, WalkThenAct, Sequence), `item` (GamePack, ItemFacts, BlockFacts, Recipe,
RecipeTable, ItemIds). Read the sources; they are short.

Golden files from today's Python: `mcb-core/golden/` (read its README). Load with `Golden`.

Reference documents in the scratchpad folder (same folder as this file): `py_inventory.md`,
`java_inventory.md`, `build_flow.md` with `part_runner.md`, `part_site_materials.md`,
`part_body.md`, `nav_port_spec.md`, `sim_calibration.md` and `.json`.

## How parallel units share one tree

- Each unit owns its subproject folder (and only what its brief adds). `base`, the root Gradle
  files and other units' folders are frozen for you: if you need a change there, put the type
  in your own unit for now and list the request in your report.
- You may edit your own subproject's `build.gradle` and lock file (for example to add a
  dependency on another unit), keeping the dependency direction acyclic.
- Publish your contract early: within your first half hour write `mcb-core/<unit>/API.md`
  (public types and signatures other units will call, each marked `stub` or `done`, under 80
  lines) and the matching compiling code. Keep both current. Other units read your API.md
  instead of asking.
- Keep your unit's main source compiling at all times: other units compile against it. Land
  changes in small steps. If another unit's code breaks your build, wait a minute and retry;
  do not fix their files; report it if it persists.
- Do not delete Python in this wave. Deletion happens after live qualification.

## Measured facts that shape the design (one bot, baseline logs)

- Placing, container use, crafting and equipping complete on the tick they are admitted.
- 26-42% of every phase was the Python request cycle (the bot idle between requests). Inside
  the server tick that gap must be zero: a worker that finishes an action starts the next one
  on the same or the next tick.
- Walking is the rest: 51% of structure, 68% of details. Structure walks are short (about 3
  blocks, 12 ticks) and frequent. So: from one standing spot do every ready task in reach
  before moving, choose the next spot by how much work it reaches, and keep bots in different
  zones so they do not cross.
- Walk speed about 0.20-0.22 blocks per tick. Breaking dirt 9 ticks (iron shovel), oak log 16
  (axe). A chest round trip in structure costs about 400 ticks, so loads should be large and
  matched to the zone a bot will work.
- With three uncoordinated bots, unfinished routes and planning time both doubled.

## Decisions on navigation (override nav_port_spec.md where they differ)

- Standing spots, reach and placement line of sight are ONE shared component in `reach`, used
  by nav, building, site prep, supply and later gather. It must not disagree with the route
  planner about where a body can stand: it uses the route unit's public `RouteGeometry` directly.
- The exact-match recheck of queued steps (navigation_segmented.py 997-1090) is not ported.
  The navigator re-reads the live world before each step.
- No uploaded planner map. Goals beyond loaded terrain are planned to the edge of what is
  loaded and extended as the body moves. Remembered terrain is an optional port for later.
- Inventory debits are read from the body's own inventory; no dependency on mcb-lab.
- Per-task movement switches (`no_placing` and the like) are not ported: abilities are always
  on. Cells a walk must not edit are passed as protected cells.
- The older comparison paths (control_loop, navigation.py, navigation_goal) are deleted with
  the rest, not kept as baselines.
