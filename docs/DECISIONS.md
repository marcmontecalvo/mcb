# Implementation decisions

Decisions in the order they were made; a later entry wins over an earlier one. The October and
November proof files and plans that the older entries were based on are no longer in the tree;
they are in git history (`git show 33cf79c6:docs/<name>`).

## Bootstrap boundary

The handoff orders milestones and requires G0 (pinned server starts, human joins,
generated C1 loads) before body qualification. This increment establishes the
toolchain, desktop lifecycle, course compiler, and authoritative bootstrap geometry
evidence. Human inspection has passed; no later gate is inferred from a build.

## Dependencies

The 26.3 server was resolved through Mojang's version manifest, checked against its
published SHA-1 and additionally pinned by SHA-256. Datapack format 121.0 comes from
the downloaded server's `version.json`. Fabric API and Loom fixed artifacts were
resolved from Fabric Maven metadata; the handoff's Loader and Carpet pins were kept.
Carpet's published asset SHA-256 matches the handoff. A Windows x64 Temurin JDK 25
ZIP is installed under `runtime/toolchains`; no machine-wide PATH changes are made.

The Fabric example-mod 26.3 build was consulted for the unobfuscated dependency
configuration. The Java verifier is original code using public Fabric tick/lifecycle
events and Minecraft APIs. No Carpet internals, jevtests code, or other baseline
source has been copied. Downloaded runtime jars are ignored, not redistributed.
Gradle wrapper files retain their Apache license headers.

Primary references:

- https://fabricmc.net/2026/09/15/263.html
- https://github.com/FabricMC/fabric-example-mod/tree/26.3
- https://www.minecraft.net/en-us/article/minecraft-java-edition-26-3
- https://github.com/gnembon/fabric-carpet/releases/tag/v26.3
- https://meta.fabricmc.net/
- https://piston-meta.mojang.com/mc/game/version_manifest_v2.json
- https://api.adoptium.net/

## Process and evidence

Python starts a background supervisor with a hidden Windows console. It owns Java's
stdin and provides only status/stop over a private bearer-token loopback HTTP
endpoint. Tokens stay in ignored runtime files and never appear in reports. This
is process management, separate from the implemented authenticated gameplay
bridge on port 8765. It must not become a
per-motor-tick RCON or console control path.

The Java verifier reads its specification before simulation, checks 2048 blocks
per END_SERVER_TICK after warmup, and sends immutable value records to a bounded
off-thread writer. The verifier checks block identity across the complete generated
clear envelope. It does not qualify fluids, scheduled ticks, block entities, body
state, restrictions, drops, or scored reset determinism. Launch IDs reject stale
evidence from earlier server processes. Human presence and human inspection are
separate facts.

Course manifests remain evaluator-only. The G2-qualified local-visibility-v1
pipeline exposes occlusion-tested observed geometry and body state; unknown cells
remain unknown. Tactical inputs derive solely from this permitted policy stream.
Do not expose evaluator manifests to decision backends.

## Qualified scope and next gates

G1 is passed for `initial-c1-survival-v1`, frozen in
`config/initial_body_profile.json`.
The handoff permits leaving capabilities unqualified. The initial C1 profile
covers movement, aiming, mining and pickup, supported by completed human
walk/jump, strafe/release, terrain, sprint and view references plus native
reach predicates and the live cancellation/death/replacement suite. Entity
attacks, combat knockback, construction and dimension travel are excluded from
this initial policy profile; their development evidence does not imply scored
qualification. Callers must use `gates.require_initial_profile`, which rejects
profile/runtime-pin drift and unsupported courses or capabilities.

Incomplete/operator-mistake human captures were removed at Marc's request.
Implementation failures remain diagnostic development history. The completed
references retain their recording hashes and client/server timing limitations.

The G2 reset foundation now reconstructs and verifies the full C1 envelope,
creates fresh generations/identities/bodies, warms the body and checks a second
terrain scan with a stable physical fingerprint. Twenty consecutive resets
matched. JSONL plus SQLite record each attempt. Native clock/weather setters
make environment normalization idempotent in 26.3; `time set noon` is not an
idempotent command when the clock is already at that marker.

G2 passed for the frozen initial C1 scope: twenty matching authoritative resets,
29 adversarial/sensor checks, native causal item scoring and durable episode
recording. Policy admission opens only after explicit begin revalidation. G2
qualification binds the evaluator source hash and sensor profile; drift blocks
scored execution. Native pickup observation runs after Inventory.add but before
Player.take because native playerTouch restores the discarded stack count before
returning. Early implementation failures remain recorded.

G3 passed: the final deterministic perception-goal C1 profile completed ten of ten
attempts. Its causal chains, complete policy ticks and source/configuration hashes
were audited; earlier failed configurations remain in the report. Provider Choice/chat
adapters have bounded requests/deadlines, zero retries and sanitized exchanges;
Atom Qwen chat and hosted OpenRouter Jev have passed real probes and C1 live
development attempts. Local SystemOne and direct-scoring
candidates have now been screened and retained as failed tactical baselines.
G4 remains open for broader actual-observation and controlled native model trials.
Upstream jevtests files
are reference-only (no root license found); no implementation was copied.
Baritone v1.20.0 artifact/API is pinned, without a client bridge or live trial.

Development planning hashes geometry, spawn, facing, target and inventory rather
than treating seed metadata as diversity. The versioned navigation plan now has
25 variants per C2–C5; C3–C5 each have 25 distinct physical geometries. The earlier
frozen plan is retained. C2–C5 reset qualification and the frozen V8 deterministic
development cohort passed; model/learned-policy qualification remains separate.
Offline exports contain actual filtered observations
with pending independent action labels. They are not synchronized demonstrations;
training and fresh holdout evaluation remain pending. The authorized hosted Jev
experiment made 23 paid calls with settled usage of $0.000637602; the verified
wallet/key cap is $1. Those are historical initial-call costs. Later screening and
a follow-up C1 trial brought authenticated settled usage to $0.004860996.

The broader synthetic useful-action screen contains 48 independently reviewed
states in three option orders. Jev completed 144 cases with 141 correct, one wrong
choice and two rejected probability sums. Atom was stopped after a shared-load
deadline; it remains a partial comparison. Marc reports concurrent Hermes agents
heavily use that service. Preserve the initial runner's admission failures as
history; the corrected runner stops rather than consuming unadmitted cases.
No native sensing, construction, calibration or full G4 pass follows from this
screen.

Synchronous Python audit serialization interrupted motor renewal and exposed
stale-action failures. Those scored batches are preserved. The event writer now
uses a bounded queue and its own SQLite connection; critical write/flush failure
invalidates the attempt before success finalization. A start event is not the
publication of the running snapshot, so the runner waits for both. Stale controls
are discarded, followed by release and a fresh observation/decision, at most three
times per episode. No action age, duration, physics or course budget was relaxed.

## Optional tandem experiment boundary

Tandem planner/tactical models are a hypothesis to test against single-model
alternatives. `tandem.py` adds independent asynchronous roles, bounded
Choice-planner strategy context, expiry/replan revision checks and stale tactical
reply rejection. `models live-smoke` remains single-model unless a second backend
and planner profile are explicitly supplied. Per-role request caps and combined
conservative remote cost are checked before world access; both roles' provenance
and request totals survive shutdown failures. A configured degraded planner policy
is recorded separately from default fail-on-planner-error behavior.

The local HTTP concurrency check uses fake model responses, and the full Python
suite passes 274 tests. No real two-model Minecraft run or winning architecture
is claimed. Free-form strategic plans, pickup interruption/resumption, later-course
model navigation and combat require their own work and evidence. The original
technical handoff and native body/physics profiles remain unchanged.

## Navigation direction (October 28, 2026)

Marc approved a new navigation direction after a code and docs review:
deterministic, tick-costed route search over observed and remembered geometry;
optimistic planning through unknown space at a penalty, with the motor still
refusing unobserved cells; walking, edits and movement macros competing in one
search; interaction goals as reachable-cell sets; survival hazards as cost terms;
and Jev setting goals, cost profiles and tactical interrupts instead of choosing
waypoints. Server-side Carpet bodies remain primary. Baritone is the reference,
and becomes a candidate motor only if MCB still loses at matched terrain awareness.
Mob avoidance is a weight, not a policy: the bot is meant to play and fight
alongside human players. The current design is in [NAVIGATION.md](NAVIGATION.md); the
original phases are in git history (`git show 33cf79c6:docs/NAVIGATION_DIRECTION_2026-10-28.md`).

## Mod split, in-mod movement, Baritone-derived baseline (October 28, 2026)

Marc decided: split the mod into independent `mcb-body` and `mcb-lab` mods so
the lab can evaluate any body; move per-tick movement and reflexes into
`mcb-body`; build the planner core (tick costs, optimistic unknown space, unified
edges) as one flagged phase with ablations. Baritone (LGPL-3.0) may be read and
its move logic and cost values reimplemented as MCB's own code with reference
notes; Baritone source is not copied. Earlier wording that no baseline source was
consulted described the bootstrap increment, not a standing rule. See
[NAVIGATION.md](NAVIGATION.md#decisions).


## Mod split implementation (October 28, 2026)

Step A of the direction document. The lab never spawns or drives a body: every
subject is a named player that may join after the request (600-tick window), so a
Carpet body and a Baritone client go through the same reset, fingerprint and scoring
code. Rules the single mod enforced via shared state were moved to their owner, not
dropped. Course control limits are a body spawn option. Motion before `course_begin`
fails begin verification in the lab. The controller watchdog is split: the body
releases controls, and the lab fails the episode only for courses that opt in
(bridge-driven bodies), because Baritone and human clients are not heartbeated. The
Python bridge keeps the single-bridge interface and fans compound ops out to both mods
so the existing harness did not need rewriting; step B can replace it. Duplicated
small helpers (player reset, interaction observers) are intentional: D9 forbids
shared code paths. Legacy qualified evidence is bound to the old source hash and must
be requalified before scored use.

## Swimming survival reflex (October 30, 2026)

Getting the head above water is allowed when `allow_swim` is false. It is a
survival reflex, never a route: `water_movement.air_recovery_command` only
surfaces straight up or steps into one adjacent column that is open to air, and
returns `{}` otherwise. Route search and `swim_command` still require
`allow_swim`, so the no-recovery-fallback rule for planned movement is unchanged.
With `allow_swim` the reflex may swim to the nearest breathable cell within the
remaining air (air / `SWIM_TICKS` blocks). Recovery ends when the eyes are out of
water (`eye_in_water`, falling back to `in_water`), not at 90 % air.

## Terrain delivery and planning start (October 31, 2026)

- **Delivered means read.** In the `sections` preset a terrain batch counts as
  delivered only when `/policy` serves it; unread sections are carried into the
  next batch. Rescanning them instead (tried first) cannot catch up with a
  controller that starts 40–70 ticks late.
- **The event log records scans, not deliveries.** `policy_sample` carries each
  section once, when scanned. What the controller received is read from the
  `policy_observation` sample ticks.
- **No discarded `/policy` reads.** Harness code waits on `/state`.
- **Plan only on a known start.** The controller does nothing ("awaiting_map")
  until the cell under its feet is admitted, instead of walking blind fallback
  steps. The body's near refresh always covers that cell, so the wait is bounded.
- **One planning lane, scoped cancels.** Search and prefetch share one worker;
  `cancel(token)` cancels only the job it names, and a superseded search
  resubmits once the lane is idle.
- **Normal awareness cadence.** `awareness-sections-64.json` (every 5 ticks) is
  the development profile; the `-fast` profiles are rejected (they slowed the
  planner).

## Build stops, supply access and /mcb authority (November 21, 2026)

- **A materials stop cleans up.** `run_build` stops on `need_materials` only when
  nothing else can be placed, so it takes its scaffolding and footholds down first; a
  later resume builds its own towers again. Run 20261121T171016886377Z left every
  tower standing.
- **Containers are opened like any other block.** A chest or shulker box withdraw
  goes through `reach_and_do`: a blocked view or reach tries other stances instead
  of failing the refill.
- **/mcb authority is open by default.** An empty or missing owner list in
  `config/companion.json` lets every player in the game command the bot; once anyone
  is listed, only the listed owners and allowlist may (UUID or name). An unreadable
  config refuses everyone. The shipped config lists the operator as owner.
- **The agent ends inspection holds.** The user never creates `<run>/STOP`; when they
  say they are done looking, the agent running the session creates it. A stop
  button on the lab page is planned (B6).

## Materials on hand for build-speed work (November 21, 2026)

B2b measures building, not gathering or crafting: a `--supply` run must hold every
block of the house between the bot and the chests.

- **The house's blocks are never spent on anything else.** Cobblestone and dirt stay
  free to use for levelling and plugs, in any order, but only beyond what the build
  still has to place. The body's water plug now gets that count (`plug_keep`); site
  prep fills with any dug-up solid beyond the house's own count (before, a block the
  house used was never fill at all). Run 20261121T180806599463Z plugged site-prep
  water with 21 of the house's 54 cobblestone, and the foundation waited 8 minutes
  for more.
- **Levelled ground is stone below, soil on top.** Fill puts cobblestone and other
  stone in the lower layers and dirt in the ground layer; exposed cobblestone in the
  ground looks wrong unless it is a path. The water plug, always under the surface,
  uses cobblestone first.
- **A build that carries scaffolding climbs on scaffolding only.** No dirt,
  cobblestone or other solid footholds, steps, pillars or bridges (`scaffold_only`:
  the planner gets no solid material at all). A place scaffolding cannot make is a
  fault in our rules to fix, not a reason for a solid fallback. The supply holds two
  stacks and the bot carries both (`SCAFFOLD_CARRY`); the foothold stock tops up
  scaffolding.
- **Dirt goes to the chests after site prep.** Once the site is level, the bot keeps
  only the dirt the house places; the rest goes into the chests then and at every
  refill. Run 20261121T180806599463Z carried dirt into the build, left a dirt step on
  the roof and tunnelled through a wall to reach it.

## Stage labs (November 21, 2026)

A whole house-large run takes 40–50 minutes, which is too slow to iterate on one part of
it. The build is split at two milestones:

- `site_ready`: the site is cleared and level, and no house block is placed yet.
- `structure_done`: only details and doors are left.

A run can stop at a milestone (`--until`) or start from one (`--from`).

- **A stage is a world snapshot, not a replayed log.** It holds the cells of the site
  box, the inventory and the chests with their contents. It is restored with the lab
  kit into a fresh copy of the seed's world. Gathering outside the site (cut trees,
  stations) is not kept: nothing after site prep depends on it.
- **The library is newest-wins per build key, and every run feeds it.** Any build that
  passes a milestone republishes that stage, with the run and commit it came from. A
  run from a stage doesn't republish that stage or any earlier one.
- **A stage is tied to its build file** (sha256). An edited template refuses an old stage
  rather than build on cells that no longer match.
- **Parts don't compete with wholes.** A stage-lab run's build key carries its segment,
  so `mclab runs`, pruning and comparisons keep parts and whole builds apart. A whole
  build stays the acceptance measure; the parts are for iterating.

## Storey build order and band stages (November 22, 2026)

The zones order builds one 8-block zone up to its roof before the next, so the body climbs
each zone's scaffolding and the walls of the next zone stand open while it does. A builder
in survival puts down the floor, takes the walls up a few layers all the way round, then
does the next floor. `--order storeys` builds the house that way.

- **Bands.** Each floor is a band of its own (`bp.storey_bands`); the walls between floors
  go up in bands of three layers (`RING`). Within a band the nearest column goes first and
  each column goes up from the bottom in one batch, from one stance. Nothing is built over
  a cell the sweep failed: a skipped or given-up cell still holds its column.
- **Zones stays the default for now.** Storeys is opt-in (`--order storeys`, run config
  `order`). On the final code the storeys structure lab beat the zones one (table below),
  but the whole-build comparison has not been run yet.
- **A band is a stage.** `band_N` is saved when the structure of bands 0..N is in, with
  the footholds standing then, so a run can start at any storey (`--from band_N`). The
  last band of house-large holds details only, so `band_5` is the structure just before
  cleanup.
- **A batch waits on its own cells.** A cell whose state can only be clicked from a batch
  cell not yet in waits for it (`_waiting`) instead of wanting a prop. A cell offered next
  to a batch cell not yet placed (the gate says floating) waits for the next plan and
  costs no try.
- **Asks are totals.** `on_need_materials` asks for the total to hold, because the
  refill tops up to it (`_hold_more`). A tower, prop or foothold ask that gave only the
  shortfall was already held, so nothing was fetched and the cell was skipped as
  `no_material`.
- **One chest trip per phase.** While structure is left, a refill carries only the
  structure (`phase_left`) and loads what was asked for first. Decor rides along only once
  the structure is in. A decor-only ask mid-structure is still served.
- **Skipped structure cells are retried before `structure_done`.** Once only details are
  offered and a structure cell has been skipped, the retry round runs then, not after the
  details.
- **Cleanup puts dug ground back in nearest-first order.** Restores join the same sweep as
  the breaks instead of going first.
- **Bodies get out.** These are fixes the storeys runs exposed:
  - A scaffolding top carries only a body that is already above it.
  - A body shut in (its whole region searched, no move off it) gets down, whatever the
    region's size. The goal decides the order: below the body, get down first; level or
    above, tower first and get down if no tower reaches it. A size limit (32 nodes)
    stood in for this until zones run 20261122T125350762344Z ended trapped on a roof
    slope of 40 nodes (b98da15).
  - No scaffolding is placed from inside a scaffolding column, because the click ray hits
    the column.
  - A body shut in on its own unbuilt cell pillars that cell's block to climb out
    (StepMotor clicks the top face of top stairs and slabs).
- **Watch, don't just count.** `mclab.build_view <run> --every 300` draws the build's
  layers to `<run>/views/` and gives a verdict (progressing, stuck) every five minutes.
  Every lab below was watched that way, and none sat still.

Structure labs (`--from site_ready --until structure`, house-large, seed 31415926):

| Run | Order, code | Job | Structure | Cleanup | Skipped |
|---|---|---|---|---|---|
| 20261122T060550689437Z | zones | 23:08 | 20:10 | 2:27 | — |
| 20261122T054201856122Z | storeys, before band stages | 22:02 | 16:10 | 5:19 | — |
| 20261122T064728624126Z | storeys, band stages | 20:58 | 17:53 | 2:31 | 2 |
| 20261122T071747687093Z | + total asks | 18:54 | 17:09 | 1:22 | 1 |
| 20261122T074325272877Z | + batch-mate wait | 21:19 | 17:58 | 3:11 | 1 (ridge) |
| 20261122T081253390045Z | + structure retry (0139f61) | 18:50 | 16:10 | 2:23 | 0 |
| 20261122T125350762344Z | zones, main (d3b27a1) | trapped | — | — | 814 placed |
| 20261122T131804981949Z | zones, + shut-in exit (b98da15) | 21:51 | 18:29 | 2:22 | 0 |
| 20261122T134204587491Z | storeys, + shut-in exit (b98da15) | 19:02 | 16:27 | 2:11 | 0 |

Same code (b98da15), one run each: storeys 2:49 faster than zones (structure 2:03, refills
36 s). Storeys runs on near-identical code spread from 18:50 to 21:19, so one pair does not
settle it; the whole-build comparison is still to run.

### Validation series (November 22, afternoon)

Site labs (`--supply --until site`): 20261122T142224546926Z, 20261122T143231913671Z,
20261122T144210171062Z on 3f8739a and 20261122T151804484862Z on b02b1a2, all 4/4 in
8:28–8:34. Two of the 3f8739a runs crafted twice from used-up ingredients; that was fixed
by keeping the newest held inventory by server tick (b02b1a2, #9).

Structure labs on d07edfc (#10, scaffold-only foothold asks), all 5/5:

| Run | Order | Job | Note |
|---|---|---|---|
| 20261122T152815791116Z | storeys (b02b1a2) | 52:20 | dirt-ask loop (fixed in #10), left out |
| 20261122T163308723728Z | storeys | 23:59 | |
| 20261122T170052910305Z | zones | 24:00 | |
| 20261122T172716055930Z | storeys | 24:41 | |
| 20261122T180636433203Z | zones | 20:24 | |
| 20261122T182906280327Z | storeys | 18:59 | |
| 20261122T185137031693Z | zones | 23:53 | 23 scaffolding left standing (#11) |

Mean job time: storeys 22:33, zones 22:46. That is a tie inside an 18:59–24:41 spread, so
**zones stays the default** until a whole-build comparison (#14). The biggest single time
loss in the series is `goal_no_progress` cutting off valid detours (about 322 s in
152815791116Z and 243 s in one zones run), because the progress check measures straight-line
distance to the goal (#13). Cleanup can leave temporaries: `get_down` can land inside the
same pocket (#11), and cleanup never retries a failed cell (#12). Neither fault came from
the storey order. The `structure_done` stage in the library is from 185137031693Z, so it
carries those 23 blocks.

Earlier runs that found the faults: 20261122T013145553434Z (props for batch cells),
20261122T021157007245Z (scaffolding top), 20261122T024835715542Z (closed ledge),
20261122T031908319185Z, 20261122T034141954170Z (scaffolding place from inside a column),
20261122T045703502025Z (shut in on its own cell), 20261122T063256626024Z.

## Companion LLM wiring (November 23, 2026)

Marc chose to build both LLM paths at once (an MCP stdio server for external agents
and in-game chat answered by the local Atom Qwen) and to run the companion on a
separate play server now, so playing and lab runs can happen at the same time. The
current design is [COMPANION.md](COMPANION.md).

- **Not the lab episode path.** `/mcb` jobs ran as lab episodes: `natural_start`
  freezes the clock, turns mob spawning off, replaces the inventory with a kit and
  the arena is wiped afterwards. A companion needs one body in a kept world, so
  the host spawns it straight through mcb-body with `keep_state` (the saved
  inventory, health and food stay).
- **One host process per play instance**, started and restarted by that
  instance's supervisor. Every adapter (MCP via the loopback control API, the
  talker, `/mcb`) calls one `Host.call(intent, args, actor)`; validation and
  authority live there once.
- **Cancel from the bridge poll.** Every blocking wait goes through
  `Bridge.state()`, so the host's cancel hook there ends any job at the next poll.
  `JobCancelled` is a `BaseException`, so runner code that catches `Exception`
  cannot swallow a stop. A stop never tears the session down.
- **Stop in code.** A chat line made only of stop words stops the bot before any
  model sees it, and a model's own tool calls run with the speaker's authority:
  players outside the owner list can chat and look (`status`, `list_places`) but
  start no job.
- **Stopping the host politely.** On Windows `terminate()` is a hard kill, so the
  supervisor first asks over `POST /shutdown` (the host halts and despawns the
  body, a logout that saves) and only then terminates.
- **Where the bot comes back (live, Nov 23).** A first start uses the world spawn
  from `level.dat`, never a guessed column (one over the ocean drowned it). Later
  starts use the last good position, which must be a dry, healthy stance on the
  ground; a start that fails there forgets it, so the host's retry uses the world
  spawn. A bot that *died* respawns at the world spawn like a vanilla player, not
  beside what killed it; the spot becomes the place `death`.
- **A body adapter owns one entity.** mcb-body adapters bind the entity they
  spawned; a retired adapter never touches a later body of the same name (it killed
  the respawned companion every tick), and retired adapters whose entity is gone
  are dropped, so dying for hours never reaches `MAX_RETIRED_BODIES`.
- **"Wood" is any log (Nov 23).** In a spruce-only biome an `oak_log` gather swept
  7 minutes and found nothing. `gather` takes a group tag (`#minecraft:logs`; the
  words "wood", "logs" and "planks" map to tags) and the planner treats it as one
  member with every other member as a stand-in: the runner already searches
  stand-ins together and takes the nearest, held members of any kind count, and a
  crafted group (planks) takes any log in its recipe slot. The member planned is one
  seen nearby, else the cheapest by the planner's cost (held ingredients, then the
  oak preference). A named id (`spruce_log`) still means exactly that log.
- **Auto-defence replaces "no combat" for the companion (Nov 23).** The first live
  gather ended "slain by Zombie" at night, and Marc asked the bot to run, fight or
  hide on its own. This overrides the Nov 7 nightfall protocol's "no combat, no
  reactive flight" for the companion (the lab's episodes still clear mobs). Python
  decides (`companion_defense.decide`: fight when armed above the health floor,
  arm from a base chest, regroup with an ally, shelter at the base, burrow into a
  sealed hole, avoid creepers and wardens, flee); the mod's per-tick `fight` op
  does the melee. The host's guard runs in every bridge poll of a job or idle and
  raises `Defend` (a `BaseException`, like `JobCancelled`); the job unwinds, the
  defence runs a step at a time until nothing threatens, then the job runs again.
  The floor (default 3 hearts) and radii are settings (`bot.json` `defense`, the
  `defense` intent), never a switch: defence is always on. The
  guard has since moved into the mod: [COMPANION.md](COMPANION.md).
- **Combat technique per target, carried out by the mod (Nov 23).** Marc asked for
  an escape that looks unlike a walk (sprint-jumping, steering from every mob,
  new spawns included), proper use of the sword, axe, spear and bow (no click
  spam; jump crits), and different methods for animals and for each mob.
  `companion_combat` maps each target type to a tactic and picks the weapon; the
  mod times crits, cooldowns, bow draws and footwork per tick, since no Python
  poll is fast enough. A fight that finds no walkable way to its target (a mob on
  a ledge) ends `unreachable` and the target is fought only from range for 30 s;
  this is a fact about the terrain fed back to the decision, not a cap on
  attempts. "No walkable way" means no path and the target not coming closer
  for 2 s: a zombie walking up to the bot is waited for, not given up on.
  Trials run through an operator-only `trial` op (never an intent or
  MCP tool) that summons on level ground in the bot's sight, and every trial of
  a matrix is fought on one flat arena the bot walks back to, so a trial
  measures the fight, not the terrain. A gather hunt fights its animal with the
  same per-tick fight motor (tactic `hunt`), never a strike in place. The
  development awareness presets see an entity by its box top as well as its
  centre (a drop sunk in snow or grass is in plain view); the frozen legacy
  preset and the awareness payload (and so the world-memory namespace) are
  unchanged. A creeper is fought by each weapon's own way of staying out of its
  fuse: an arrow from range, a sword or axe hit then a sprint away, a spear's
  jab from past its 3-block fuse (`outreach`); only bare hands walk away. Design:
  [COMBAT.md](COMBAT.md).
- **Weapon swaps are measured, not assumed (Nov 23).**
  - **Swaps:** a spear's charge opens a fight before a swing weapon only when it kills sooner (`companion_combat.charge_first`). Alone, a swing weapon's first crit lands on arrival; after a charge the swap resets its cooldown. A 10x matrix measured the charge-then-sword slower than the sword alone (zombie 3.5 s against 2.7). A lone spear still charges, and jabs up close rather than backing off for a run-up.
  - **Archers:** a skeleton, stray or bogged is a threat out to 16 blocks, its bow's reach, whatever the threat radius. A group fight was called clear with the third skeleton shooting from past 12.
  - **Trials:** a trial never leaves a summoned mob alive into the next one.
- **The owner may order the bot to attack a player, and only the listed owner may
  (Nov 23).** Marc asked for `/mcb attack <player>` and the same from MCP and the
  in-game chat model. Auto-defence still never fights a player: the mod refuses a
  player target unless the request carries `allow_player`, which Python sets only
  for an `attack` job against a player (`ActionLogic.allowedTarget`, pure and
  tested). Who: `attack` is a trusted intent (owner or allowlist; the operator
  through MCP and the API). A player target is stricter: an empty owners and
  allowlist lets everyone command the bot but names nobody, so it does not let
  anyone hit a player; that needs the operator or a name or UUID the config lists
  (`allowed(..., listed=True)`). The bot is never its own target. The owner **may**
  name themselves (the target is whoever is named; the order is theirs); to forbid
  it, refuse `actor.name == target` in `Host._check_player_target`. A target in
  creative, spectator or invulnerable ends the job `invulnerable`: it is not a
  failure. The operator-only `trial` op stays off `/mcb`, MCP and the chat model. Design:
  [COMBAT.md](COMBAT.md#ordered-fights).
- **In an arena the bot hunts every wave mob and fights to the end (Nov 24).** Marc wanted no
  12-block defensive radius in the arena: all five ravagers of a wave must die wherever they are.
  `attack {arena}` reads the match's wave mobs from `arena_status` and takes the nearest, walking to
  one it cannot see. While the hunt runs, the guard stands down (the hunt is already the defence).
  The fight has no health floor, because an arena has no shelter, no burrow (its blocks are
  protected) and no way out, and a match is lost only by dying. Outside an arena, the floor and
  the guard are unchanged. Arena designs, protection and waves: [ARENAS.md](ARENAS.md),
  [ARENA_RUNTIME.md](ARENA_RUNTIME.md).
- **Nothing in a poll touches storage (Nov 23).** The guard runs inside the motor
  loop, so its threat check reads only memory. The place graph reads its places
  once and writes every change through; one graph owns a world's places in a
  process. A fresh archive connection in the guard once froze the body 8.9 s
  while sqlite waited (combat matrix 20261123T211141Z).
- **The lab dashboard drives the play server too, from the files (Nov 24).** Marc
  wanted the arena and combat work in the dashboard, and new things to appear there
  without dashboard changes. The `arena` and `combat` families (`mclab.play_runs`)
  run the operator's own scripts and `mcplay arena` in a child process bound to the
  play instance, so the dashboard has no second copy of their logic and never
  touches the lab's arena lock. Choices are read on every page load (arena plans,
  wave presets, `combat_trial`'s weapons and mobs); a new kind of play run is one
  `PlayRun` entry. Rejected: generating forms from each script's argparse. It loses
  types and choices, and it would let the page run any script with any flag.
- **The dashboard is a wizard fed by schema hints (Nov 24).** Marc found the
  one-page form of checkboxes and `+`-joined strings unusable without reading the
  code. Now: what to test, then which mission, then its settings, into a run list.
  Fields stay generated: the server adds hints to the schema (help per choice,
  checkbox catalogs, a wave builder, per-kind labels), so a new kit part, mob,
  arena or wave preset shows up as a new checkbox or option with its text, and
  the stored config stays the same plain string the scripts already take.
  Weapon and armor materials are separate dropdowns (default iron) rather than
  one checkbox per tier per item, so diamond or netherite gear is one choice. A
  mace is not offered until the mod's `CombatLogic` knows its smash attack: a
  kit part the bot cannot fight with would only make runs fail. **Closed Dec 18:**
  `CombatLogic` knows the smash (combat slice 2), so the mace is a kit part (with wind
  charges as a utility item, `ui/src/kits.ts`, `src/mclab/arena_kits.py`). Rejected: a
  hand-written form per mission (it drifts from the scripts).
- **A match waits for its people, who say `/mcb ready` (Nov 24).** Marc started a
  match naming himself before the server was up; the mod refused it at once
  (`participant_offline`). A fixed delay would guess wrong both ways, and starting
  the moment a player joins drops them into a fight while the world loads. So the
  start waits for each named player to be online and each human to say ready, with
  a timeout and the dashboard's cancel as the way out. `ready` alone in chat counts
  too, so it works before a new mod jar is installed.
- **The play server is open to the LAN; nothing else is (Nov 24).** Marc wanted to
  join from other PCs at home. `"lan": true` in an instance config sets an empty
  `server-ip` (every interface) for Minecraft's game port only; `server_host`
  stays 127.0.0.1 and the bridge, supervisor, companion API and dashboard stay
  loopback, because they take commands with a bearer token over plain HTTP.
  `online-mode` stays on, so joining still needs a real account. The lab keeps
  loopback. `mclab server start` still refuses a `server.properties` whose
  `server-ip` differs from the config, and says what to write.
- **Arena matches get their own server: a void world with a lobby (Nov 24).** Marc
  wanted PvE, PvP and kill-race matches with friends who are not operators, teams of
  2v2 to 8v8, and a real stop. Choices: a third instance (`arena`, `mcarena`, game port
  25566, LAN) with an empty void world, so the play world is untouched and nobody needs
  `/tp`; a lobby at spawn that the first match builds (`mclab.arena.world`), arenas
  built beside it on demand, and the match taking players from the lobby to their pads
  and back (`start`'s `exit`). The dashboard collapses to two cards, **Arena** (one
  wizard: arena, game, players with teams and an Op box, waves, matches) and **Combat
  trials**; build, stop and remove go to an advanced **Arena tools** section, kept for
  random worlds later. Every match runs through the long-lived `arena-hunt.py` job (the
  old **Start an arena match** row returned at once, so the dashboard thought nothing
  ran and could not stop it); cancelling it stops the match on the arena server. The
  roster is a list of `{name, team, op}` (`RosterEntry`) checked against the arena's
  own teams and `per_team` from its plan before launch. In a team game the bot fights
  the other teams' players as well as wave mobs; a teammate is never a target and never
  in a harmful splash. Phase 1 had one bot; several bots and an "add a bot" button
  followed (see "Several bots in an arena match" below).
- **The arena's scoreboard keeps the match and the series (Nov 24).** The kill board
  vanished at every match end, so a fight's result showed as 0, 0, 0. Marc asked for each
  player's kills per match, a running total in the lobby, and damage dealt, taken and
  healed per player for an after-fight read on who was effective. It had to read well
  from 1v1 to 8v8 and 50 mobs against 7 players.
  - **Three surfaces, each doing one job:**
    - The live sidebar: kills, who is down, wave progress. It keeps its final state when
      the match ends.
    - A chat recap after every match with the detail: kills, downs, health dealt, taken
      and healed, the top damage dealer starred. Chat holds it after the board moves on.
    - Between the matches of a series, the series standings on the sidebar: team wins
      and series kills. At the series' end, a chat recap of the totals.
  - **Sidebar as a table.** Fixed-format values, so a line can read "Red · 2 alive … 3",
    not just a name and a number.
  - **Fitting 15 lines.** Heads are kept and players fold into "+n more" per team.
  - **Damage is measured as health really lost** (absorption included, overkill not),
    not the hit's nominal amount. A hit is dealt only to wave mobs and enemies.
  - **Healing:** instant health is credited to whoever drank or threw it; other heals go
    to the player healed. Natural regeneration counts because it is health back in the
    fight.
  - **Ownership.** The mod owns the match board and recap, since it knows them exactly
    as they happen. Python owns the series, since only it knows the series. It sends
    the standings through two small, validated ops (`arena_board`, `arena_recap`), never
    a command string.
  - **Results.** Rows keep `players` (the full per-player tally) instead of `kills`.
- **The after-action recap is a pixel-aligned table (Nov 24).** The first live recap was
  free text, "Name: 9 kills, 1 down · dealt 212.2 · …". It ran across the chat, the
  numbers didn't line up between players, and the bold ★ drew as a blob. Marc asked for
  it to look nicer.
  - **The layout.** Columns: Kills, Downs, Dealt, Taken, Healed.
    - Numbers are whole, coloured by column, with zeros dimmed.
    - In team games, team rows of totals sit in the same columns as the players.
    - The top dealer's damage is gold, and a plain ★ sits after the last column.
    - The exact tenths, and kills split into mobs and players, are on hover.
  - **Alignment.** Words are measured in the default font's advances and the gaps are
    padded with spaces (4 px) and bold spaces (5 px).
    - It is exact from 12 px, and the minimum 8 px gap is off by a pixel only at 11.
    - Rejected: fixed-width characters (the chat has none), and
      tab-like separators (" | ") that still drift by name length.
  - **Hover rather than more columns.** Mob and player kills, and health to a tenth, would
    widen the table past the 320 px chat.
  - **One renderer.** The series recap became `arena_recap`, which carries the numbers;
    the mod draws them with the same `ArenaRecap.table`. It replaced the generic
    `arena_say`, which nothing else used.
    - Rejected: a Python copy of the font table. It would be a second renderer to keep in
      step.
    - The protocol moved to 3.
- **The lab checks the arena mod's protocol before a match (Nov 24).** The new lab sent
  `series` to the old mod, which refused it. The match ended silently after `/mcb ready`.
  The series board and recap also treated a refusal as an older mod and went on, while the
  start failed outright: two answers to one gap.
  - **The check.** One protocol number, reported by `arena_list` and checked for an exact
    match before anyone is asked to ready. Both the dashboard's Start and `arena-hunt.py`
    check it.
  - **Why an exact match.** The lab and the mod ship from one checkout, so a difference
    either way is a stale install.
  - **Why a number.** A capability list would have to name fields as well as ops.
  - **Why not tolerate old mods.** A board that degrades quietly hides the stale install the
    check exists to report.
  - **Later refusals.** A board or recap the server refuses after the check is reported as an
    error. The series is not stopped for it, since its matches and record stand.
- **The bot ranges a player it cannot catch and sticks to one it can (Nov 24).** The
  dad-and-son series (20261124T164259Z, 2 wins in 5) showed a sword chase after a player
  running at the bot's pace, shots 0, with a bow and a Loyalty trident held. Choices: the verdict
  is *measured* (gap history across looks, with a hysteresis band) and not a static profile, since
  a foe walking in or standing still is best met with the sword, and slowness changes the answer
  mid-match; the ranged order is bow first, then a Loyalty trident's throw (the bow needs no
  retrieval, and a non-Loyalty trident would be thrown away); a named weapon is still the owner's
  word. Players are looked at every 60 ticks and mobs every 200, since the fight op follows one
  uuid and a runner changes the picture in seconds. Target commitment: a chosen player is kept
  until gone, stuck, pressed (another within 4.5 while it is over 6 away) or, after a 2 s hold,
  much nearer (half the distance), so the choice can neither flip-flop nor strand the bot on a
  kiter; "stuck" is a ten-second memory that ends by itself, not a failure count or a ban, and it
  is never traded for another stuck foe. No attacker uuid exists in the damage events, so being
  hit by the other player is read as that player pressing in (proximity), which is a proxy; adding
  `hurt_by` uuids to `fight_done` would make it direct. Wave mobs keep the old kept-unless-heavier
  rule.
- **Open:** rotating a long session's `events.sqlite3`, and the live night test of the
  defence (built, not yet run against real mobs).

## Several bots in an arena match (November 24, 2026)

- **Decision:** a match can have several copies of the bot (2v2, 3v3, bots and people
  mixed, up to 8 a team). Each bot is a body with its own host, session, talker and
  files (`companion_fleet.Fleet`, up to 16); the mod's body hub routes and tags every
  event and command by body id. The bots are `MCBot` (id `default`), then `MCBot2` …
  `MCBot99` (`mcbot2` …): the roster name decides, so nothing else has to say which
  names are bots. The naming lives in `mclab.companion_names`, which imports nothing
  heavy, so the dashboard and `play_runs` share it with the host.
- **Why not a "bot" argument everywhere yet:** the arena hunt is the only caller that
  needs several bots now, so only it and the API routing (`bot=`) know about them. The
  MCP tools still drive the first bot. Single-bot runs keep the flat result row and the
  old call shapes (a `bot=` goes out only for a bot that is not the first), so history
  and tools do not change.
- **Bots fight each other:** a bot's foes are the live participants of the other teams,
  bots included; a teammate bot is never a target or in a harmful splash. A bot cannot be
  an operator (refused in `play_runs` and in the roster form).
- **Failures:** a bot that cannot be put in stops the series with a reason (exit 2), and
  a bot that is not ready stops it too; nothing counts failures or bans a bot.
- **Open:** the live check (a 2-bot PvE match, then a 2v2 with one person and one bot a
  team), the same wave feed and event load with many bodies, and a `bot` argument for
  the MCP tools.

## Bot names and team marks (November 24, 2026)

- **Renamed bots keep their slot.** A rename is an entry in the server's name book
  (`bot-names.json`, `companion_names.BotNames`), not a new bot: the fleet id, profile,
  saved state and memory stay, and the slot name (`MCBot2`) still means that bot so old
  rosters keep working. One book read by the host, the dashboard and the arena scripts
  replaces "a bot is whatever matches `MCBot<N>`" everywhere a bot is told from a person.
- **Rename restarts the bot in place.** The game name is the Carpet fake player's name,
  so a new name needs a new body: `Fleet.restart` rebuilds the member under the same key,
  so the first bot stays first (requests without `bot=` still reach it). A bot with a job
  is not renamed: the dashboard says to do it between matches instead of breaking one.
- **Team marks, not team colours.** Red or blue name text is hard to read over sky and
  grass, so an arena team has no colour; its prefix is a `■` in the team's colour.
- **Every team its own colour (December 24, 2026).** The game has no chat colour called orange
  or purple, so those teams took the palette colour of their place in the match, and an orange
  team in third place was green. `Palette` now maps orange to `gold` and purple to
  `light_purple`, wherever the team sits.
- **Team skins (December 23, 2026).** The client shows another player's skin only when Mojang
  signed its textures, so the red and blue skins were drawn (`mcb-body/skins/draw_skins.py`)
  and signed once through MineSkin, with Marc's go-ahead; both are public there. What came back
  is in `team-skins.json`, and `verify_skins.py` checks it against Mojang's keys. Red has a
  chevron and blue two bars, so they differ by shape too. A bot wears its team's skin for the
  match and its own afterwards (`TeamSkins`). People keep their own. The other six teams'
  skins were drawn and signed the same way on December 24, each with its own mark.

## Lobby menu after the first playtest (November 28, 2026)

- **Pickers, not cycle buttons.** A 26.3 dialog has no real dropdown that can save on
  pick, and a cycle button hides the other choices. Settings became a list of settings,
  each showing its value and opening a screen of choices. Picks are a per-host draft in
  the publisher (no lobby revision, so ready players aren't reset per click), saved
  together by one `settings` action.
- **Respawns, not lives.** "3 lives" read as ambiguous. The host sets respawns 0–10,
  each player's own or shared per team. Only Team Battle counts them; waves and the
  kill race always run as elimination, so their screens don't offer them.
- **An empty kit pool means every kit.** A pool that lists kits by id goes stale as soon
  as the dashboard adds one (a new Healer never showed up). Empty now means the whole
  library, so new kits appear live; the old four-starter default is migrated on load.
- **Answer station clicks on the action bar.** A sign that opened the menu covered the
  countdown it had just started. Signs and G's Ready shortcut now answer over the
  hotbar, and any click that starts the countdown closes the menu.
- **G stays static.** The client opens `#minecraft:quick_actions` with no server packet,
  so the server can't make it live. It gets four shortcuts instead of one button that
  opened the real menu.
- **Strip match gear in the lobby, not at match end.** Players arrive back over several
  ticks, so the mod strips a named player when they stand in the lobby and play in no
  running match. The request lapses after 200 ticks, so a player who left keeps their things.
- **A server reboot resets the lobby; a host restart doesn't (Marc, Nov 28).** After a
  reboot the old seats, bots and settings mean nothing: the bots were gone and the start
  waited for them forever. The supervisor's launch id tells a reboot (new id) from a
  host restarted by the same supervisor (same id), which keeps the lobby and respawns
  its seated bots.

## Team coordination: reflexes and captain (November 28–29, 2026)

*The captain was removed on December 28, see "Bots on a team are peers".*

Evidence and tables: [TEAM_COORDINATION.md](TEAM_COORDINATION.md), section 9.

- **Target choice is the squad's reflex, never the LLM's.** The squad's rules
  (`companion_squad.py`) run on every look from the match status. The captain
  (`team-coordinator-v2`) answers humans and changes the plan; a quiet turn is an empty
  answer. Naming targets on a timer lost 1 of 6 symmetric matches and cost 4 s a turn.
- **A call weighs a foe, it never overrides.** A called or peeled foe's distance is
  divided by a weight, and an enemy in the bot's face still comes first.
- **A team's look is 60 ticks, not 30.** Every look ends the fight op and drops a drawn
  bow. At 30 a raid squad fought 14% less and cleared 3.67 waves against 4.33; at 60 it
  cleared 4.67 and 4.33. A faster reaction has to come from preempting the fight, not
  from shorter looks.
- **`--solo TEAM` is the A/B control.** That team gets no squad rules and no captain
  turns; the series file records it.
- **Start the arena server with `.env` when the captain should play.** Without it the
  host logs `team coordinator disabled` and the run measures the reflexes alone.
- **No Java change in this pass.** Enemy player health in `arena_status` is wanted for
  the squad's call, but the tree held other sessions' uncommitted Java work, so the mod
  was not rebuilt.

## Raid squads: roles, captain strategy, ladder verdict (November 29, 2026)

Evidence and tables: [TEAM_COORDINATION.md](TEAM_COORDINATION.md), section 10.

- **Three bots on auto are the raid default; the squad is not.** On `raid-ladder`
  (netherite, 10 to 100 mobs a wave, every arm fails) three uncoordinated bots cleared
  8.0 waves and dealt 9718 damage a match; the squad 7.33 to 7.5 waves and 7853 to
  8127; the squad with the Qwen captain 7.0 to 8.0 and 6941 to 8716. One bot alone
  cleared 4.0. The differences between the three-bot arms are within a match's spread.
- **The medic stays out** until a squad matches the solo bots: the user's rule. (December 23: with a medic
  the squad did better than the same kits on their own; see [TEAM_COORDINATION.md](TEAM_COORDINATION.md).)
- **A squad look is cut short only when a quicker look can change the plan:** a peel,
  a teammate at `PEEL_HEALTH` or less, or, for the medic, a teammate at `REGEN_AT`.
  At `REGEN_AT` for every role nearly every squad fight op was cut to 60 ticks.
- **The captain sets a strategy (`stack`, `spread`, `kite`, focus, leader), never
  targets.** It mostly calls `kite`, which slows the clear and saves no deaths.
- **A wave may hold more mobs at once than its arena** (`mob_cap`, 1 to 128, arena
  protocol 9), for challenge raids of 50 to 100 mobs.
- **The next squad change is preemption, a mod change:** a squad bot must learn of a
  teammate's danger without ending its fight op.

## Target architecture: Java does the work, Python is a thin layer (November 29, 2026)

The user's decision. It extends "Java plans, Python asks" ([ARCHITECTURE.md](ARCHITECTURE.md)) from
routing to the task logic.

- **Target.** Everything a bot does in the world runs in the mod: body, sensing, route
  and terrain planning, motors, and the build, gather, site-prep and cleanup logic.
  Python keeps only the LLM captain and chat, the lab (run scripts, stage snapshots,
  digests, analysis, dashboard) and the MCP and control APIs.
- **Port on touch.** A change to task logic that still lives in Python is made by
  porting that unit to Java, with its tests rebuilt in Java, in place of editing the
  Python. Port a whole unit at a time (all of site prep, all of the structure loop):
  half a loop on each side adds round trips and keeps two pictures of the world.
- **One copy.** When a unit's Java version passes its tests and the same stage lab the
  Python version passed, the Python version is deleted in the same change, with its
  tests. Until it is deleted, a call into a superseded Python path raises: it is a bug,
  never a fallback.
- **Why.** The build reads a Python memory of the world that lags the server; the mod
  reads the live world. With several bots and a person on one site, one live picture,
  no round trip per action and state shared in one process matter more than quick
  Python edits. Mod rebuilds are expected to be rare once the logic settles.
- **First cleanup: the Python route controller** (surveyed Nov 29; not run-verified).
  There is no Python pathfinder on the live path: `body_search.py` only builds the plan
  request that Java answers. What still runs in Python every tick of a companion run is
  `SegmentedController.decide` (`navigation_segmented.py`), reached through
  `native_driver.drive_native`: it asks for plans, picks and trims the route, runs the
  terrain-edit state machine and decides arrival. Three parts repeat logic the mod
  already has and go first: `terrain_steps.StepExecutor`/`prepare_step` (Java
  `StepMotor`), `gap_jump.py` (`GapMotor`), and `_move`/`_follow_route`/`_safe_motion`
  (`RouteMotor`). `BodyTerrainSearch` is a live fallback after an "unreachable" plan and
  goes once the route-steps plan covers those cases. Search code with no companion
  caller (`navigation.path_to`, `paths_from`, `walkable_nodes`, `neighbors`,
  `NavigationController` search, `navigation_goal.py`) is still used by `natural.py`
  and the battery's hill check, so it goes when those move to the Java route path.

## Several bots and a person on one build (November 29, 2026)

Evidence for the raid verdict: [TEAM_COORDINATION.md](TEAM_COORDINATION.md) section 10.
Not built yet; this is the agreed direction.

- **Raid coordination is parked.** The fight preemption that was next would at best
  bring a squad level with three bots on auto. Team work moves to building, where it
  is required: uncoordinated bots each plan the whole template.
- **The world is the only record of progress.** What is left is the template minus the
  live world. Who placed a block (this bot, another bot, a person) never matters, and
  a cell already right is a success, never a failed try.
- **No fixed split of the house.** A bot takes a short-lived claim on a small piece of
  work (a wall run, a roof slope, a floor's decorations), with an expiry; a claimed
  piece is less attractive to others, not forbidden. A person never has to claim.
- **Chat is the readout of claims** ("I'll take the roof"), written in code. The LLM
  captain turns what a person says into claims and reassignments; choosing work stays
  in code.
- **The mod pushes block changes.** Any change inside a registered site, by anyone,
  reaches every bot working there. Protected cells, scaffolding and temporary blocks,
  chests and stock are shared per site, not per bot.
- **Start small and measure.** One bot on the new code must match today's stage times.
  Then 1 bot against 3 on a small clearing, a water fill, one storey band and the
  details. Under 2x with three bots is a fault to fix before the whole house.

## Java migration, first wave (November 30, 2026)

Rules: [ARCHITECTURE.md](ARCHITECTURE.md). State and next steps: [ROADMAP.md](ROADMAP.md). The build unit of
"Several bots and a person on one build" above is now partly built (shared board, zones,
claims in `mcb-core`); see IMPLEMENTED.md for what is and is not done.

- **Port the behaviour, not the lines.** One implementation per idea, in the lowest unit
  that needs it. Tests live apart from production code and share test equipment (the
  simulator and fixtures); no per-unit fake bodies.
- **One live world view for all bodies.** No per-bot world memory and no uploaded planner
  map (the planner searches loaded terrain). Remembered terrain is optional and comes later.
- **Stance, reach and placement sight are one shared component (`reach`).** Not ported from
  Python navigation: the exact-match recheck of queued steps, per-task movement switches and
  the older comparison paths.
- **Abilities are always on, in sessions and in tests.** The default walk allows everything.
  A restriction is allowed only when it is the thing a check is about; it is named in the
  case and travels with that one request, so nothing stays off afterwards. A caller may add
  protected cells, costly cells, doors to keep shut, reserved items and an explicit
  no-fall-damage flag.
- **Descent (owner direction, Nov 30).** A body high up gets down by dropping, priced by
  exact fall damage against its health, in stages where possible. It never needs scaffolding
  to descend. Too hurt means eat and wait, not fail. A hungry body with nothing to eat cannot
  heal, so that walk ends `too_hurt_to_drop` rather than wait forever (seen live Nov 30).
- **One cut list for planner and step motor** (`TerrainBlocks`, now in `base`), wide enough that a
  body shut in by anything ordinary can cut its way out: all woods, leaves, building stone,
  wool, concrete, glass. Never on it: containers, stations, spawners, beds, doors. A place
  the caller wants kept is the caller's to protect or price. Consequence seen live: a goal
  sealed in stone is no longer unreachable; the walk cuts in, bare-handed if it must.
- **A filter for build output names Gradle's folders, not every folder called `build`.** The
  building unit's Java package is `com.vulpine.mcb.core.build`. `**/build/` in `.gitignore`
  kept 136 of its files out of the first commit, and the same broad match hid them from the
  mod source hash, the jar inputs and the run provenance inventory. Found when the clean
  main checkout failed to build before anything was installed from it; fixed in all four
  places with tests (`tests/test_instances.py`, `tests/test_run_provenance.py`). Run
  provenance now also covers `mcb-core`, where the route planner and navigator live.
- **Planner and motors judge a step by one shared rule** (`StepShape` in `route`). Two live
  failures came from the planner offering what a motor refused: the ladder let-go and the
  dig-down step.
- **Bodies working together never carry more than the job needs** (kept as a named
  regression test). A worker does not break the floor it stands on or seal its last way out.
- **Checks before speed claims.** Simulator speedups count only when every run finishes the
  same work.
- **Unit order after build:** gather, then companion goto and follow jobs, then combat guard
  and attack, then squads later (the Nov 29 raid verdict measured squads below three bots on
  auto), then named places (a small Java place book) with the sqlite world memory dropped.
- **Deleted with the owner's confirmation (Nov 30):** the Baritone/natural comparison flows
  (last used Oct 26 / Nov 7), the scored legacy courses driven by the Python controller (last
  run Nov 12; their acceptance entries are marked historical), the model-execution and tandem
  experiments (last run Oct 26) and the per-run planner knobs. They existed only to drive the
  Python controller. Record: `migration/py_nav_delete_plan.md` (git history)
  section 7.
- **A hand dig never wears a tool** (`StrikeSlot`, owner question Nov 30). With no suitable
  tool, the body keeps the selected slot if it holds nothing or an item without durability (a
  full inventory of dirt digs normally). Only a durable item is switched away from: to the first
  hotbar slot without one, else to a main-inventory slot swapped up in the same tick. With
  nothing but durable items it digs anyway.
- **Arrival is judged on the ground.** A body whose route ends in the air waits for its landing
  before it is centred or replanned (`Frame.airborne()`); `STUCK_TICKS` bounds a body that never
  lands. A wait to heal before a drop is standstill evidence, not a standstill.
- **A live check removes what it builds**, in `finally`. Leftovers failed the next check.
- **One plan over all the stands of a goal.** Reach, ReachAny and StandOn goals are one search over a
  set of ends, each with a price (unsound place stand, another body's claim or presence). A stand the
  motor proves bad is dropped until a block near it changes. Only the stand walked to is claimed.
- **A stand a walk could dig out is a stand.** Its two body cells may be cut by the planner's own
  `CutRule`, it is floored, and the target is in sight with those two cells open, so no edits are left
  after arriving. Stands whose sight needs more cuts are not offered. A walk never cuts the blocks it is
  asked to reach, nor its own footholds.
- **A partial route must beat every place before it.** A search that hits the node cap is followed to the
  node with the least estimate left only if that estimate is below the least so far by `PARTIAL_GAIN`. The
  bar falls only when the partial route is walked to its end, so it ends without counting retries. Where
  the dig field does not reach the start, the straight-line estimate has its own bar; the two are never
  compared. An exhausted search is a true `unreachable`.
- **Build: cells go to one body whole, with their items.** A pot and its plant split across bodies
  never got placed. A body loads only what the chests can fill, and site work is split into
  contiguous regions. A body must keep a way out of where it stands (`Egress`).
- **Gather: a want is split across bodies by quantity,** not as one shared step graph. Crafting is
  instant; walking is the cost. Delivery into a chest replaces the storage pass. Strip mining is
  dropped. A failed step replans; there are no failure limits.
- **Gather: a full body without a chest throws away what its work brought in** (`Body.drop`), never
  what it carried before or anybody of the job wants, and only where that frees a slot. Where it is
  tight it digs a short side tunnel, so it does not pick the items up again. Drops are followed by
  uuid; the job keeps one record of where its bodies have searched.
- **One flood rule for cuts** (`RoutePlanner.floods`): fluid beside or above a cell floods it, fluid
  below does not.
- **A wait for the sensor ends when the sensor shows it.** A blind wait remains only where a clean
  reading may still be stale (before the final door repair).
- **Companion: a moved goal turns the walk, it does not restart it** (`Body.redirect`), once it moved 2 blocks or a
  quarter of the way left. A follower starts a block past its distance and the navigator ends the walk.
- **Walks leave other jobs' cells alone.** Gather and build walks, `goto` and follow ask the hub who owns a cell, in the
  walk's dimension, at every plan and every edit (`WalkRules.others`), not a copy from its start: a job that starts or ends
  mid-walk counts, and a job in another dimension keeps nothing of this one. A plan older than the job is caught at the
  edit, which is stopped and planned again without blaming its edge. A build whose only way to its chest crosses another
  job's cells defers the fetch and reports `job_chest_unreachable` (changed December 2, below; owner's call still pending,
  handoff 5.2).
- **Companion: one job_stop per bot** ends its job, queued jobs, walk and running action in one tick. The Java queue
  is first come, first served per body; the Host worker keeps ordering Python and Java jobs until combat is Java.
- **Companion: what a player is and what a bot may know are apart.** The `Players` port answers for everyone online in
  every dimension; the job applies the 64 blocks of sight and the last place seen.
- **Companion: `/mcb stop` is for companions, by name.** It ends the work of bodies spawned with `companion: true` and
  nothing else, so a lab job on the same server goes on. Bare means the only companion; with several it stops none and
  lists them, `/mcb stop <name>` stops one and `/mcb stop all` every one. It ends work in the mod, without Python.
- **A step keeps its reserve item by item,** never as one total: a cap on a total refuses steps whose materials the
  reserve does not touch. One rule (`StepRules.spendable`) for the mod's motor and the simulator's.

## Replacing a worn tool (December 2, 2026)

Owner's rule, in the Java gather planner (`Replacements`; offline only).
- **A tool that mines its own replacement's material keeps mining** and is replaced when it breaks: no replacement,
  lesser tool or stockpile up front.
- **A replacement that needs what the job will not produce is made before the mining that would break the tool,** so the
  body is not left mid-job without it.
- **Mixed jobs are judged by what the job's own mining yields before the tool runs out:** the held tool supplies the
  replacement when the material is on hand, or its uses cover mining it and the work wants more than the replacement
  takes of at most one item of it (what is wanted in excess is mined last of that material). Otherwise the material is
  mined without the held tool. A tool that mines only its own material counts the replacements' share in that gather.
- **Work that comes after a replacement waits for it** (`GatherStep.Hold`): the body does not start it while the plan
  says so, even when the step before it cannot start; it does other work meanwhile, or the job ends with what is missing.
  Mining that makes a replacement without the worn tool does not wear that tool, also when the lesser one breaks. That
  covers the digs that make room for a station (`Niche`) and taking a crafting table up again: they dig by hand or with
  another tool, or elsewhere, and wear a spared tool only when the station can be placed no other way. Material that only
  the bare hand can mine without the worn tool (logs, for an axe) is part of the replacement like any other.
- **A replacement that cannot be had is given up, and the worn tool is used** (owner: do not come back empty-handed).
  Once the job's search has found no source for something the replacement takes (the same not-found verdict that ends a
  want as missing, after exploring; no timer or failure count; a full inventory is not this), the plan makes no copy for
  that body (`Options.unreplaceable`): the hold lifts and the worn tool spends what it has left on the waiting work. The
  job reports the replacement's missing material (`missing` rows with `replaces`), even when the work gets done, and the
  work's own shortfall if the tool breaks first. A new assignment looks again; a tool that is gone is planned for as
  for any body.

- **What is at hand is counted from the whole pack** (#66, December 29): held ingots or a held furnace mean less to mine, and
  what another planned craft uses, or an earlier replacement, does not count. When all of it is at hand and other work waits
  for the new tool, everything mined with that kind waits too, so it is made first. No lesser tool is made for material nobody
  needs.
- **A job whose wants are met is done**, also when its tool broke on the last block. Nothing is left to do with a new one; the next
  job makes it if it needs it.
- **The worn tool is spared by hand work too** (#66): a block changed by a tool (a stripped log), a crafting table taken up and what stands in
  front of a block are broken with the lowest other tool, or by hand.

## FOUND.md pass (December 2, 2026)

Offline gates only; every item is listed in `migration/HANDOFF_2026-12-01.md` 5.3 (git history), and the
questions left for the owner in 5.2.
- **A hindered walk is nobody's fault.** A walk cut short by another body, another job's cells or the clock says so
  (`Action.hindered`). Its callers defer or retry instead of blaming the target; it is no stall evidence (`StallWatch`
  returns IDLE), keeps its explore point, counts once, and is no progress. A body held up on every walk is therefore ended
  by its worker's useful-work rule (`no_useful_work:<reason>`), not by a counter of its own.
- **A tree is one unit** for the felling elbow and the walk goal: a log is a target only when every log of its tree is
  roomy, and the best targets are whole trees (`MineTargets`). No body pillars up to a canopy.
- **A drop is searched for only as far as it can have moved** (`DropWatch`); a drop two failed walks away is left.
- **A cancelled task's lying drops go to the job's pool of strays,** so another body picks them up.
- **A build behind another job's cells withholds its shortfall** while a chest it cannot reach is unread, and says
  `job_chest_unreachable`: what an unread chest holds is unknown, not missing.
- **The simulator's inventory is the game's:** a selected slot and an offhand, the tool in hand wears.

## A shut-in build bot breaks out through its own block (December 2)

Owner decision, final. A build bot that has shut itself in gets out, in this order:

1. **A door.** Walks go through wooden doors and fence gates, so a body with one is not shut in. Doors are never broken,
   and a shut iron door is no way through, unless its button, lever or plate is on the body's side.
2. **A drop** it survives (priced by fall damage against its health).
3. **A scaffold climb-out** (`Egress.climb`, `ScaffoldMoves.climbOut`). Then whatever else its own planner finds (a
   ladder, water, a cut through ground nobody owns, spare blocks to stand on).
4. **Its own block.** It breaks template blocks its own job placed, steps out, and they are put back (`BreakOut`,
   `BreakOuts`, `ShutIn` in the building unit).

The order is a preference, not a reason to walk off from work. A drop, the planner's walk out and the break-out wait
until the body has nothing left to do where it is. A column is raised ahead of that work, so nothing closes over where it
goes, but not while an untried drop leads out. (Dropping first made three builders on the house-large roof jump off,
climb back and jump again until the job ended `blocked`.)

Rules of the last step:
- Only blocks on the `TerrainBlocks.BREAKABLE` list (plus stairs and slabs) that a worker of this job placed. Never a
  door, container, station or bed, a cell the job did not place, another job's cell, a protected cell, or a block that
  holds scaffolding, a support or a body.
- A block comes out only if it can go back: it drops its own item, or the build has a spare of it.
- Fewest blocks first (at most two), then the fewest spares needed, then the shortest way out.
- While the body is behind them the blocks are held out of the plan, so nobody (itself included) puts one back. When it
  is out and nobody stands behind them, the hold ends and the empty cells are ordinary open work from the board's audit.
- A way that fails is left alone for `Deferrals.AVOID_TICKS`, then may be chosen again: no permanent ban.
- When nothing may be broken, the job says so (`job_shut_in`) and the others go on.

Amended the same day, closing four ways a bot could stay stuck or the job end wrongly (order and block choice unchanged):
- **A job is not done with a bot shut in.** It gets out and the block goes back first, also in a job that ends with the
  site or the structure. If nothing gets it out, the job ends FAILED with the new stop `shut_in`; `blocked` would say
  that work is left undone, which need not be so.
- **The end of a job does not wait out an avoid time.** When it would otherwise end with a bot shut in, the failed
  break-outs are brought back at once: each once on the ground as it is, and again whenever the ground has changed since.
  A block that went out and back as it was is no change. This is tied to what changed, not to a timer or a failure count.
  Since December 29 the same holds for a fall and a walk out by the bot's own planner.
- **A break-out outlives its breaker** (December 29). When the breaker leaves the job, a bot behind the same blocks that can take the
  rest out goes on with it. When none can, it is over and each finds its own way, rather than waiting for the job to fall idle.
- **A bot in the breaker's way helps.** Behind another's break-out, standing on its block or on the only spot to break it
  from, a bot breaks the block itself if it can and may, else makes room.
- **A way whose walk failed gives way to the next one,** down to the break-out. A fall whose walk failed on the ground as
  it is no longer rules out breaking a block.
- **Shut in means kept from somewhere** (`Egress.trap`). On an island or a floor that ends at the site no walk leaves
  because there is nowhere to go: such a bot is not shut in, and its job does not end `shut_in`.

A boxed-in walk no longer excludes a stand for the body that walked. A failed walk to a stand outside the pocket of a
body that is shut in blames nothing: the body gets out, and the stand is as good as before. `boxedIn` is no longer a count of planner expansions: it is
a start with no way on (`startStranded`) or a start enclosed in a region of a few blocks (`RoutePlanner.enclosed`).

Limit: provenance is kept for the running job only, so blocks that an earlier attempt at the same build placed are not
broken.

## Another job's cells and finished builds on the way (December 2)

Owner decision, final (handoff item #3). Two bodies on one house are one job, so crossing a gap in its own unbuilt wall
is fine. This is about cells that are not the walker's job's:

- **A way blocked by another job's cells is a wait, not an end.** A build whose only way to its chest (or any stand)
  crosses another running job's cells does not end `blocked` / `fetch_unreachable` for good. The body does any other
  work it can reach. With nothing left it can do, it says what it is waiting on (which job, which cells) and idles. It
  tries again when that job ends or its cells change (a door goes in, a wall section is placed or removed): tied to what
  changed, not to a timer or a failure count.
- **Finished builds stay protected.** Built Dec 3 (`JobHub` kept entries, `job_release`, `mcb-kept.json`; live check passed, `scripts/check-build-kept.py`). A finished build's cells stay owned after its job ends, so no walk (build, gather,
  goto, follow) breaks its walls, roof, floor or glass. Walks go through its doors. A finished build without a door is
  walked around, never cut through.

Replaces the earlier behaviour in `migration/handoff_companion.md` ("does not wait for the
other job to end"). First bullet built Dec 3 (builds only): the nav layer re-plans a failed walk once with `others` off and fails `others_cells` when that succeeds (also when the walk has no stand at all under its own rules but has some with their cells allowed); a build waits on the owner (`job_waiting`, snapshot `waits`) and retries when it ends or its cells change. Gather, goto and follow keep their old give-up. Second bullet built Dec 3 too. Both checked live together Dec 3 (`scripts/check-build-kept.py`, 14/14).

## Gather work pool, step 5 (December 3)

Built from the owner's Dec 2 rule (one work pool, bots share veins and trees, bulk stops at the count;
[GATHERING.md](GATHERING.md)):

- **A body's want of a raw item is its piece, decided once.** `GatherWorker.decide` sizes each raw want of the request
  to what the body holds plus its piece of the team's shortage, before the satisfied check, the plan and `giveUp` read
  it. Sizing in one of them only let another plan the whole want: two bodies of a refill held 65 of 64 and never
  delivered. A help quota is not the team's and is brought whole.
- **No new deposit while the work in hand covers the shortage.** A free body neither walks to nor fells in reach a
  deposit nobody sits on while those others sit on are to give what the team still lacks; it joins a vein or waits
  declared. Rejected: letting it start and relying on the stop rule, which fells a whole extra tree.
- **The count may be passed by one per body.** A break or tree under way when the team reaches the count finishes
  (4.5); tests allow it (`twoBodiesShareOneTree` 64 or 65, sand 64 to 66).

## Parity P1 decisions (Dec 4, 2026)

- **Open before cut.** A refused wooden door, gate or trapdoor is opened once (`spot_opened`) before nav cuts or
  routes around it. Iron ones are never hand-opened (`HandOpened`).
- **Earlier cuts stay open.** The route planner overlays every earlier cut on the path (`addEarlierCuts`). The old
  RecordedClimb goldens stood on cut cells and were re-pinned. Search grew from ~100 to ~4,000-5,600 nodes on that
  fixture. Watch live planning time.
- **Restock is required.** `BuildContext` has no null restock. The host runs a gather errand with the house protected
  and the build's items kept, and the 2nd identical failure ends `gather_failed`.
- **Waiting for help is not a stall.** In gather scenarios, a `help_coming` waiter is exempt from the stall check
  while another body progresses.
- **Pooled bodies may crowd a finishing vein.** The g3 proximity limit was raised (one seventh of ticks), following the
  Dec 2 pooled-deposit decision.
- **No stance, no walk to a drop (Dec 6).** `_stand_y` returns None when the known map has no stance within
  STAND_SEARCH. A drop with no stance below it is treated as still falling (a remembered unseen one is forgotten),
  never built up to: scaffold course 20261206T045758965375Z pillared 4 scaffolding to a stack last seen mid-fall over
  the pit. `walk_to` keeps the named height when no stance is known.
- **No room, no walk to a drop (Dec 6).** A full body does not walk to what it dug: it would lie at its feet. Mining
  hands what lies from its breaks to the job and ends `inventory_full`; the worker makes room first (unwanted gains
  put away or thrown, the kit brought along kept), then picks up the strays of still-short items near it, as a player
  would. Found in battery full_inventory run 20261206T151224494924Z, which chased cobble it had no room for for ~450
  ticks.
- **An ingredient is picked for the count it takes (Dec 6, #27).** The cheapest option by unit price can be a single
  held item; past its stock the planner takes the option cheapest beyond its own stock, as a player would use the logs
  in hand for a chest rather than one stray plank and a tree. An option crafted or converted from another option of the
  same slot is never that choice: it draws on the very stock that ran short (g2 crafted oak wood out of its planks'
  logs and stranded the iron pickaxe).

## Doors on finalization walks (December 6, #33)

- **A walk through a finished house opens its door and shuts it behind, as a player does.** It does not keep the door
  shut. `WalkRules.keepShut` is for doors that must never open (another crew's, a pen); a finalization walk that set it
  would plan around its own front door or shut the bot inside. The body closes each door it opened once it is through
  and out, or once it goes by without using it (`HandOpened.behind`, PASSED_BY 2.5 blocks). A template door the walk
  leaves in the wrong state reads as a USE on the build board and is set right in DETAILS.

## Build walks: leaves in the house are cut, the house is never a shortcut (December 6, #34)

- **Leaves grown into a cell of the house are in the way, not the house.** A template cell that holds leaves it does
  not want is not protected: the walk cuts them as any leaves, and the build then places the cell. The template's own
  leaves and the caller's protected cells stay protected.
- **The house's own blocks are never priced for a walk, laid or not.** The Python runner's `_guarded` priced placed
  build blocks at `BUILD_BREAK_COST` (300); in Java that would put a wall cut ahead of the door, the survivable drop
  and the scaffold climb-out, and it contradicts the December 2 owner decision "A shut-in build bot breaks out through
  its own block" (`BreakOut`: door, drop, scaffold, planner, and only then a block this job placed). The cost-300
  shortcut is what cut the same walls again and again in the house-large lab (ROADMAP B2b). So the audit gap for a
  costly set is closed as superseded, not ported.
- The rules are worked out again when the board changes, but a new object is handed out only when what they protect
  changed, so a walk's own dig elsewhere keeps the rules every walk shares. The Python build runner keeps its
  `_guarded` copy until it is deleted with the rest of the Python build path.

## A failed edge is remembered across walks as a price, not a ban (December 6, #47)

- **What failed on an earlier walk costs more on the next.** A player does not climb the same broken vine 25 times,
  but will try it once more when it is the only way up. Each body keeps `EdgeHistory`: the first failure adds 40
  ticks (about nine blocks of walking round), and each failure doubles it, up to 1280. The planner adds it to the
  edge, so a way round is taken when it is cheaper and the edge stays usable when it is the only way.
- **Forgiven by evidence, not by time.** Walking the edge safely forgets it, and so does any block change next to it
  (the change may be what made it fail), whether a walk is running or not. One way only: failing up says nothing
  about coming down. A body in the way (`route_no_progress` with the crowd on the edge) leaves the edge out of this
  walk only and is not remembered.
- Within one walk nothing changed: an edge the motor just failed is still left out until the world near it changes,
  with the one cleared retry before the walk gives up. No counts, timers or bans were added.

## An animal in the way is hit once, not walked round forever (December 6, #48)

- **What a player does.** Walking into a cow is the push; when that fails (the route motor reports
  `route_no_progress` with the crowd on the edge), a player hits it once and it runs off. The walk does the same:
  one plain hit at the nearest animal whose box is in the edge's swept box, then it replans with no hindrance. An
  animal that comes back is hit again each time it stops the walk, until it dies and drops its loot.
- **Only what nobody would mind.** Farm animals nobody owns: never a person, one of our bodies, a pet or tamed
  animal, a name-tagged animal, a villager or golem, or an animal that hits back or brings friends (wolf, llama,
  bee). With anyone like that among the blockers, nothing is hit and the walk stays hindered `body_in_way`.
- **No collateral.** Only blockers on the edge are candidates, never one merely beside it, and the hit is sprinted
  so a sword never sweeps the herd. It takes no motor slot (`MotorPort.strike`). A hit that could not land (out of
  reach, out of sight) leaves the walk hindered as before.

## A block under the feet is placed from the edge, side anchor or top face (December 6, #53)

- **What a player does.** To put a block below and beside where they stand, a player sneaks to the edge and looks
  down. That is true whether the face clicked is the top of the block under the cell or the side of a wall next to
  it. The motors only leaned out for a top face; for a wall anchor they clicked from the middle of the block, where
  the face is hidden behind the block the body stands on, and the step stalled. Both now lean out for either.
- **Unseen means unknown, not empty.** With the base of the cell unseen and no wall beside it, the motor has nothing
  it can judge and ends `native_edit_geometry_unknown` at once, so the navigator treats it as unknown geometry. With
  a wall beside the cell the block is placed against the wall, as a player would, whatever is under it.
- **No retreat was added.** The audit listed the lean retreat as missing; both motors already step back toward the
  source centre before aiming a layer at or above the feet. A sim test now pins it.

## A build carries foothold stock and walks over to a site it cannot see; no step cap (December 6, #38)

- **Footholds.** The crew holds a stack of foothold blocks, as a building player carries dirt to stand on.
  - It takes `Supplies.FOOTHOLD_STOCK` (32) with its first chest load.
  - It tops the stack up once it is below `FOOTHOLD_LOW` (8): on the next chest trip, or on a trip of its own.
  - It takes dirt, then cobble, and never the build's own block while dirt is there.
  - Scaffolding it holds counts as the stock.
- **Survey.** The server reports block changes, not chunks loading.
  - `BuildBoard.recheck` reads the job's unknown cells again each tick. It sets template verdicts and bumps the
    version, and leaves scaffolds and foreign blocks alone: a block found on loading was nobody's edit.
  - A worker with nothing else to do and more than 24 blocks from the nearest unseen cell walks toward it, 16 blocks
    at a time (`Scout.survey`).
  - Unseen cells within 24 blocks still end the job `site_unknown`: fail fast, with the reason.
- **No step cap.** The Python `max_steps` is not ported.
  - The stall rule, the 60-tick blocked rule and fail-fast after the 2nd identical failure already end a job that
    makes no progress.
  - A cap would only cut short a job that is still progressing.

## Fallen scaffolding is followed and picked up; idle towers come down through cleanup (December 6, #37)

- **Decision.** The build job tells `Fallen` of every cell where scaffolding gave; the shared `DropWatch` (moved to
  `reach/drops`) follows each item from that cell. One body claims each drop at rest and walks onto it; the mod does
  not collect for it. A drop is left after 2 failed walks (a walk cut short by another body or the clock does not
  count). Cleanup holds while a drop lies or may still appear.
- **No targeted reclaim.** The Python runner picked the nearest idle towers a short tower needed. Java does not: a
  short tower defers, and once only deferred work is left the phase flow takes idle towers down and the new tower is
  built from what is picked up. A player finishes what can be finished first; live plans' cells stay held
  (`ScaffoldPlans.held`), so a bridge never loses its own root.

## Walk-dug ground is restored by the build job, from the walk's own record (December 6, #36)

- **Decision.** The navigator reports what each walk broke (`Action.broken()`, first state seen per cell). The build
  job wraps each joined body so every walk it starts is watched, and fills the holes as cleanup PLACE tasks. No
  world diffing and no second record of breaks: the walk that broke the cell is the one source.
- **Scope.** Only ground in the job's box at or below the house's ground line; never the house, a passage cut
  above the ground (the crew still walks it), or cut trees and plants.
  Fill order: the block itself, its certain drop, then (natural ground only) the soil/stone filler. A hole nothing
  held can fill does not fail the job: it is named in `job_unrestored` and the job ends `done`, the same way a
  scaffold nobody can reach is left and named.

## Footholds at a tree are taken down by the fell, from the walk's own record (December 6, #31)

- **Decision.** The walk reports what it placed (`Action.placed()`); `Fell` takes down those near the tree (within 6
  of its logs) after the last log, top first, one walk per block it cannot break from where it stands. No world
  diffing: the walk that placed the block is the one source, as with `Action.broken()` for #36.
- **Scope.** Only blocks near the tree. A bridge or pillar placed on the way there is left: it is a way, not a
  foothold, as a player leaves a bridge they may cross again. A foothold the body cannot take down never fails the
  fell; `Fell.leftStanding()` names it.

## House-large on the Java build driver: what the live runs changed (December 7, #59)

Each item below came from a live house-large run on `scripts/run-build-java.py`; the run id is the evidence.

- **A door to shut sits beside the places.** A door, gate or trapdoor whose only difference from the template is
  its open flag (`UseCell.toggle()`) is offered in the pool beside the places once the breaks are done, ranked after
  them. It does not hold the places back. Prep uses (a hoe or shovel on dirt, a plant for a pot) still do, because
  what is placed rests on them. Run 20261207T074435634117Z shut the door, the next walk inside opened it, the places
  left the pool, `Worker.walkPointless` cancelled the walk, and the crew shut the door again, for two hours at
  1224/1227. Tests: `order/BuildOrderTest#aDoorToShutSitsBesideThePlaces`, `DoorShutLastTest`.
- **The placer judges a block by the build's own table.** `PlacementLogic.matches` ignores what the build ignores
  (`States.ignoredFor`) plus what one click cannot decide (connection sides, `open`, a rail's curved or sloped
  shape). A straight rail's shape must match. Run 20261207T064200753928Z placed a detector rail across its target;
  the build broke it as wrong twice and failed for want of redstone. Curved and sloped rails take their shape from
  their neighbours, which is a known limit, not a fix.
- **A broken block of the build's own materials is picked up.** `Fallen` follows its drop (`DropWatch.at` with the
  items) as it does fallen scaffolding, and one body picks it up and uses it, as a player would.
  Test: `BrokenMaterialsTest`.
- **A walking body fights a hostile that closes in.** The walk reflex used to step back one block and replan; a
  cave spider killed the body after nine replans without a swing (run 20261207T040005699536Z). A healthy body now
  fights a melee hostile that comes close, with the body's own fight op (the nav `Defense` port). Creepers, wardens,
  ravagers and guardians, or a body at the fight floor, still back off. Two fights in a row that time out end the
  walk `under_attack`.
- **A build whose last body died or left fails, naming it.** `leave()` records why the last body went (`died` at
  zero health, `left` otherwise) and the next tick ends the job FAILED on it. Before, the stall rule was the only
  way out, and the driver waited 100 minutes after the body died mid-restock.
- **A cooked batch that cannot be fetched is a failure, not a cooking wait.** A batch on its retry tick was
  labelled a declared `furnace_cooking` wait, which stops the stall clock, so run 20261207T002756705445Z waited half
  an hour between collect walks that all ended `boxed_in`. It is now a FAILED `furnace_not_emptied` block. A cooking
  wait is declared once, with the furnace's own end time.
- **A gather run on another job's bodies drops them itself.** A build's restock errand runs a gather under the
  build's id; when it stalled it left through the hub, which took the body out of the build mid-tick.
  `JobHub.runs(job)` tells a hub-started job from one run on another job's bodies.
- **Swim starts.** A body on a lily pad (feet at 63.09) swims to the surface cell at `floor(y)`, where water is
  read. A body afloat under a hanging vine gets its swim moves as well as its climb moves (`SwampVineStartTest`
  replays that run's terrain). Both had ended walks `boxed_in` for half an hour.
- **Check fixtures.** The scaffold fixture restores a deep floor in kit-sized batches (LabKit's 64 placements per
  call) and refills it with the body sent to the spawn, so the body is never inside a cell the kit refills.
- **Scaffolding reaches the chimney and the attic chain.** Run 20261207T102309873028Z ended `blocked` at
  1214/1227: no stand reached the hopper on the chimney's brick wall or the top chain of the attic lantern, and no
  tower went up. Now a tower may stand 4 blocks out when nothing within 3 serves (`Towers.farTowerCells`: the
  chimney's near columns are all roof), and a cell whose tower stands on a floor nobody walks onto (the annex roof
  under the chain) gets a scaffolding column up onto that floor first, then the tower (`Scaffolder.wayUp`, from
  `Walks.before`). The rest followed: the campfire on the hopper, its trapdoors, the lantern, and both doors last.
  Tests: `LiveChimneyTest` (that run's stage, finished and cleaned up), `ScaffoldUpTest`, `scaffold/TowersTest`.
  Giving up floating cells whose neighbours to build were all given up was tried and dropped: the given-up golden
  showed it also drops floating cobblestone a player would put in off a scaffold, and once the chimney was reached
  nothing was given up.
- **A body walks under a hanging scaffold.** Run 20261207T112155596344Z stalled at 1199/1227: the body asked 153
  times to step one block onto the birch floor under a scaffold (bottom=true) at head height, and each walk ended
  `unreachable` with nothing expanded. With break abilities, `RoutePlanner.headroomOk` read the scaffold as a block
  it could not break and so as no stance; it now passes any cell that `clearColumn` already judges clear of the body
  (scaffolding collides only with what is above it). Test: `nav/HangingScaffoldStandTest` (that run's terrain through
  the real `Navigator`).
- **A failed step-off is not asked for again unchanged.** Stepping off a cell a block goes in (`Scout.vacate`) and
  surveying are walks for no cell, so a failed one set nothing aside and the next decision chose the same stand. Such a
  stand is now a dead end for that body until a block changes (`Crew.deadEnd`, keyed on the board version). A stall
  stop also names the failed op's reason (`...during goTo -5,69,67: unreachable`). Test: `VacateWalkTest`.
- **Result.** House-large details from `structure_done` passed on the Java driver: run 20261207T120905061720Z,
  1227/1227, 0 wrong, 0 missing, 828 s, lanterns crafted by the restock errand from the chests' raw iron and coal.
  On the same mod, house-large from bare ground passed site, structure and details in 1,757 s (run
  20261207T122532593915Z) and shut-in passed all three phases in 11 s (run 20261207T122513899099Z), which closes #59.

## The Python build runner is deleted, not kept as a fallback (December 7, #57)

- **Decision.** Once the Java build job passed small-house, shut-in and house-large live (#59), the Python build path
  was deleted whole: runner, job wrapper, site prep, scaffolding planner, order simulator, placement sight/state,
  progress watch, temporary-block list and the scaffold course. `scripts/run-build.py` now names the Java driver. There
  is no switch back (Java target, port on touch).
- **Tests.** Tests of deleted Python were removed, not ported: the Java unit tests and the frozen goldens already pin
  that logic. Python tests stay only for what Python still owns (templates, site box, checkpoints, the lab report, the
  preview and the driver's arguments).
- **Goldens.** The golden JSON stays as frozen fixtures; their generators went with the Python they ran. A change to a
  golden is now a Java test change, reviewed as one.
- **Retired check.** The scaffold course (`scaffold-course`) is gone: `scaffold` (Q2), `scaffold-challenges` (Q3) and
  the build's own towers in `site-fill` and `small-house` cover scaffolding.
- **Not yet on the Java driver.** Multi-bot builds (`--bots` > 1) are accepted but have not run live; that is the next
  build check, not a reason to keep the Python runner.

## A Java fault is checked against the old Python first (December 7, #71)

- **Decision.** Before a Java fault is debugged or a fix designed, the same case is looked up in the old Python, at
  Nov 3 (`1fcbf683`, before any Python was deleted) and in the last tree before the file's deletion (`9b37a088^`
  build, gather, supply and companion jobs; `fb1f55fd^` goto, follow and defense; `18450385^` the nav engine). If
  Python handled it, that is ported. The comparison is recorded in
  [migration/FIX_PARITY_MATRIX_2026-12-07.md](migration/FIX_PARITY_MATRIX_2026-12-07.md).
- **Why.** The scaffold top-up was re-invented as a trip of its own and broke three sims; Python had solved it by
  riding the visits the body made anyway. A fix called from fewer places than Python called it is invisible to a
  dead-code sweep; only a per-fix comparison finds it.
- **Way out of a site.** Java keeps its whole-site walk check before a place (Python's one-step `has_exit` let a body
  close the stairs behind it on a wall top, Nov 30), and counts a fall the body survives as a way out, as Python's
  navigator did.

## `goto` is the only walk op (December 7, #72)

- **Decision.** The body ops the Python navigator sent (`follow_route`, `follow_step`, `follow_gap`, `plan_route`,
  the planner uploads, `route_policy`) are deleted, not kept for tools: every walk is a `goto` on the Java navigator.
- **Why.** Nothing sends them since the Python engine went (Nov 30), and a second way to drive the motors kept a second
  set of permissions and a reflex no walk used.
- **Left open.** A walk has no threat reflex of its own (the deleted one ran only on `follow_route`); threats on a
  walk belong to the combat deciders' move to Java (#75).

## Named places are a Java place book (December 7, #75)

- **Decision.** Home, death and the places a player names live in the mod (`PlaceBook` in `mcb-core/companion`,
  saved to `mcb-places.json` beside `mcb-kept.json`). `home` and `death` belong to one body; every other name is shared
  by all bodies in that dimension. The mod files a companion's home where it first stands ready (only if it has none)
  and its death spot when it dies. Ops `places`, `place_set` and `place_remove`; a `goto` can take `{place: name}` and
  ends `unknown_place` (listing the known names) when there is none.
- **Deleted.** `place_graph.py`, `companion_places.py` and the placed-station records (`RECORDED_BLOCKS`). Chests a
  body has looked into are known from its crew (every `container` op reports to it), so the base-weapon search reads
  the crews only.
- **Why.** A place stored in the Python world memory was invisible to Java jobs, and two bots each had their own book.

## Teams and directives are a Java team book (December 7, #75 slice 2)

- **Decision.** The teams, their blackboards (plan, strategy, messages, claims) and each bot's directive live in the
  mod (`TeamBook` in a new core unit `mcb-core/combat`), one book per server, in memory only. Python sets and reads it
  over ops and `GET /teams`; the fleet keeps no team state of its own. Clearing the teams leaves directives alone (the
  fleet resets them through the tactic op).
- **Deleted, not ported yet.** The squad reflexes (`companion_squad.py`: the team's call, the peel, raid roles and the
  medic's heals) go with the Python board and come back inside the Java fight (combat port plan, slice 3); until then
  a team fights as solo bots, which the Nov 29 raid ladder measured as level with or better than the squad.
- **Why.** The combat deciders move to Java next and read teams on every look; a Python-only board would have to be
  pushed into the mod each tick. One book also means every bot reads the same teams.
- **Plan.** The combat port is cut into slices, each on its own branch merged green to main
  (`migration/COMBAT_PORT_PLAN_2026-12-07.md`, git history).

## December 2 review follow-ups settled and implemented (#92)

Owner decisions on all open questions from `migration/HANDOFF_2026-12-01.md` (git history) section 5.2:

- **Stray drop lifetime reads the world (`P13`):** Strays are not kept indefinitely and do not hard-code 5 minutes. `Drop`
  carries remaining `ticksLeft` (`UNKNOWN_LIFETIME` / `UNLIMITED_LIFETIME`) and `DropView.despawnTicks()` exposes the server
  despawn setting (`VANILLA_DESPAWN = 6000`, `NEVER_DESPAWN`); `Strays` expires entries after pickup, despawn in loaded
  chunks, or `min(MAX_LIFETIME (6000 ticks), world/item despawn timer)`.
- **Build tool conservation (`P18`):** Builds conserve high-tier tools like `gather` (`BlockTable.lowestTool` picking the
  lowest adequate tier, most worn first within a tier, or `Body.BARE_HAND` when no tool is needed and hand harvests) in
  site/structure breaks (`Tools.breakTool`), `Feller`, `ContainerRun`, and `Delivery`.
- **Chest reachability before reporting unreachable (`P20` / `P20b`):** Bots actively get to reachable chests rather than
  giving up:
  1. `BodyOps.container`, `ChestLids`, `ContainerRun`, and `Delivery` detect and clear lid blockers on *both* halves of a
     double chest (preferring full cubes, waiting via `OTHERS_CELLS` on another job's blocker, never breaking protected cells).
  2. `StandSearch` offers ungrounded pillar stands (`PILLAR_MAX_DROP = 32`, 64 since December 30, independent of `cuts == null`) when a floating
     target has no off-target stand and the column is placeable (`Spots.stands` 4-arg, `Ends.reach`).
  3. On `unreachable` or `no_spot`, `ContainerRun` invokes `FootholdGrab` (`GRAB_WALK`/`GRAB_BREAK`/`GRAB_PICKUP`/`GRAB_WAIT`
     for entity pickup delay) to harvest safe nearby natural dirt/cobble/stone before pillaring or bridging.
  4. `Worker.survey` uses `SupplyLedger.peek` / `Peek` instead of raw `WalkThenAct`, so lid clearing, foothold grabbing, stance
     retries, `not_a_container` removal, and `Action.OTHERS_CELLS` waits all apply to unread chest surveys.
  5. When a chest is genuinely unreachable (e.g. inside bedrock), both `job_chest_unreachable` **and** `job_shortfall` are
     reported (`unreadUnreachable` / `unreadChestUnreachable` withhold guards removed).
- **Targeted idle wakes (`P21b`):** `Crew.around()` replaces the job-global `avoidChanges` stamp with `Deferrals.allAvoided`,
  waking idle bodies only when a `(cell, stand)` pair their own decision hit lapses or is unheld.
- **Broken double chest invalidation (`P24`):** Splitting a double chest drops stale reservations at both halves (`CrewStock.split`),
  and `ContainerRun.act` switches mid-walk `WITHDRAW` to `PEEK` whenever `known()` is false.
- **Enclosure check parity (`P19`):** `Egress.shut` derives its radius from `RoutePlanner.ENCLOSED_BLOCKS` (`9`), matching
  the pathfinder's enclosed check (`Planning`, `WalkFlood`).
- **Clean walk stop on gather reassign (`P4` / `P4b`):** `Fetch` (`walking`, `wrapUp`, `wrappedUp`) and `ContainerRun`
  (`walking`, `stopIfClean`) let `ChestTrip` abort clean chest walks immediately or settle after an active transfer/put-down
  without marking `fruitless` when stopped short without gain.
- **Defaults accepted (`P12`, `P14`/`P14b`, `P16`):** Cave air pockets stay open; whole-tree gathering accepts slight
  multi-body overshoot (~315–320 logs on a 300-log want); the unlocated `"84 probes"` reference (`P16`) is dropped.

## Underwater swimming, diving, and chest looting (December 9)

- **Keep `ReachWorld.standable` dry-only:** Submerged chests (shipwrecks, flooded ruins) are lootable without treating
  mid-water as solid ground: `ReachWorld.swimmable` identifies swimmable 2-block water columns, `StandSearch` adds
  `Stand.UNDERWATER` (`+15` cost, keeping dry/surface stands preferred) for wet `USE` and `BREAK` targets while keeping
  `PLACE` and pillar stands grounded, and `WalkFlood.swimMoves` expands outward through water only from already-wet
  cells so dry floods never wade into oceans.
- **3D diving and vanilla oxygen budgeting (`Breath`):** `RouteGeometry` exposes `submergedStance`, `diveSafe`,
  `airEscapeTicks`, and `surfacePath`; `RoutePlanner.withBreath(Breath.Body)` budgets underwater moves with a 2-slot
  Pareto frontier per cell, conservative descent/ascent/swim rates, `OXYGEN_BONUS` Respiration scaling, and breathing
  effect checks (`water_breathing`, `conduit_power`, `breath_of_the_nautilus`), exposing `airShortfall()`,
  `diveTooDeep()`, and breathable-only `partial()` endpoints. `Navigator` (`Breathing` `BREATHE` phase) compares
  `plannedAir` from `w.input` (avoiding false `too_deep_to_dive` when live surfacing refills air during a sliced search),
  surfaces and refills before deep dives or on depth-aware `RouteMotor.drowning` aborts, and settles wet `BREAK`/`USE`
  arrivals underwater.
- **Submerged chests & Carpet sneak parity:** `ChestLids.blocker` ignores `blocks.liquid` (waterlogging never blocks a
  lid), `ContainerRun` skips empty-hand `FootholdGrab` on `too_deep_to_dive` and retries one `"drowning"` `CLEAR_BREAK`
  via `CLEAR_WALK`, and `ActionPackTraceMixin.afterUpdate` applies vanilla `LocalPlayer.goDownInWater()`
  (`-0.03999999910593033` Y velocity) when a Carpet-controlled bot sneaks in water. `SimBody` mirrors vanilla `+4/tick`
  air refill, `breath_of_the_nautilus` pause-without-refill, `oxygenBonus` drain scaling, and depth-aware drowning in
  `tickBreak` and `treadWater`.

## Chests read together, missed stands set aside, furnaces worked between cells (December 15)

From the nine faults of house-large run `20261212T161806024778Z` (FIX_PARITY_MATRIX, "Dec 15").

- **Chests are re-read together, less and less often.** `Supplies.old` returns every readable chest at once,
  once the newest read is `lookInterval` old. The interval starts at 200 ticks, doubles after each re-read that
  finds nothing, and stops at `MAX_LOOK_AGAIN` (1,600). A fetch that gains something or any change in chest stock
  sets it back to 200, so a player's late refill is still found. Nothing is re-read for items a furnace is already
  cooking.
- **A stand missed twice is a failure, not a longer wait.** A repeated `(cell, stand)` avoid doubles (400 to
  3,200 ticks). At the 2nd repeat `Worker.missed` fails the cell `missed_stand` in `Deferrals`, which backs it off
  the usual way. A change near the cell or the stand, or the cell being done, starts the count over. `Batch`
  prefers a stand that still works off its centre for places.
- **Restock does not wait for avoids to run out.** `BuildJob` restocks once every deferral left is stanceless
  (`onlyStanceless`), even while an avoid is live. Abandoning cells and ending blocked still need `onlyNoStance`,
  so a job never ends while an avoid could still clear.
- **A body out gathering is away from the site.** While its gather errand runs, `Supplies` leaves it out of the
  ground split and of who pays for which cell, so a chest refilled meanwhile goes to whoever is still building.
  `Worker.recall` calls it back, without a `job_gather_failed`, as soon as the build no longer lacks anything it
  went for. Python paused the whole build for a refill, so it had neither case.
- **Smelting belongs to the crew, not one gather errand.** The build's `Smelting` component (on `Crew`, rather than
  more methods on `Crew` itself) collects a ready batch between cells and loads a furnace ahead of need: always in
  details, and in structure when there is no `until` or 100+ places remain. One body loads at a time per crew and a
  failed load waits 200 ticks; `SmeltPlan` still splits a batch over several furnaces. Two identical failed
  collects from one furnace mark it occupied (fail fast) instead of retrying it forever. While a furnace cooks what
  the job still lacks, the job neither restocks nor ends blocked, and idle bodies report `job_wait
  furnace_cooking` once per batch.
- **Furnaces are guarded like chests and outlive the phase.** Crew furnace cells join `Crew.guarded()`. An
  `until_structure` build hands its batches over (`Furnaces.handOver`) instead of releasing them, its snapshot
  lists `furnaces`, the checkpoint keeps them, and the next phase's `build` payload notes them so `details`
  inherits and collects what structure started.

## Multi-bot build coordination, cleanup safety, and next-sprint execution model (December 15–17)

From Fixes #10–#25 across live 2-bot and 3-bot `house-large` qualification ([IMPLEMENTED.md](IMPLEMENTED.md),
[FIX_PARITY_MATRIX](migration/FIX_PARITY_MATRIX_2026-12-07.md)):

- **Overlap checks use the body AABB, not only the feet cell.** A standing bot occupies `0.6 x 1.8` (+ `0.005` margin),
  so `Crew.bodyIn` and `Scout.vacate` judge overlaps by box while excluding the moving worker's own ID.
- **Crafting carries explicit per-ingredient budgets.** Vanilla recipe-book autofill spends arbitrary matching ingredients
  (e.g., birch roof planks used for sticks); `Body.craft(recipe, times, table, uses)` binds exact `uses` budgets down to
  `ActionLogic.chooseCraftItems` alongside peak free-slot reservation (`Supplies.SPARE_SLOTS = 2`,
  `Crafting.extraSlotsNeeded`).
- **Global `no_stance` yields to live peer cover/reach, and fallen towers retry with bounds.** Before setting a target
  globally `no_stance`, `Scout.unreached` verifies no peer holds its cover/standing tower (`heldByOther`) or reaches it
  within local/permission/walkability constraints (`markPeerReached`), preventing ground bots from evicting a rooftop
  teammate's descent tower on tick order. Fallen `DOWN` towers retry up to `ScaffoldPlans.MAX_TOWER_RETRIES = 2` via
  alternative tower placements instead of staying locked in `towered`.
- **Cleanup never undercuts an active peer's walk or climb, nor stalls on unreachable strays.** `Crew.walkScaffolds`
  and `Crew.scaffoldBusy` shield connected support scaffolding while a peer walks or climbs; `Fallen.open(tick)` lets
  settled unstandable stray drops drop out of `cleanupLeft` so 100%-complete builds do not stall in `CLEANUP`; and
  `BuildJob.reportShareDone` decouples future-phase `DETAILS` smelting (`waitingOnCook`) from `STRUCTURE` `share_done`.
- **Raycasts unhold `minecraft:scaffolding` first.** Vanilla `ScaffoldingBlock.getShape` turns into a full solid cube
  when the actor holds scaffolding; `StrikeSlot` prefers empty/plain slots for breaks/uses and `BreakTask.start` equips
  before raycasting `nearestHit`.
- **Next-sprint execution direction (grounded in 1/2/3-bot scaling data).** Moving from `1.87×` at 3 bots (`793.16 s`)
  toward linear scaling requires replacing single-action stop-to-replan loops with **continuous compound plans**
  (multi-drop `PickUp` sweeps, lookahead planning while walking, corridor-filtered `world_changed`, and live GPS-style
  mid-run route/plan patching), fixing **water-edge `route_swept_geometry_unknown_or_unsafe` / `unreachable`**
  transitions (`63 → 91 → 109` occurrences), and adding **direct peer handoff plus cost-and-capacity-gated courier
  resupply** (respecting free slots beyond `SPARE_SLOTS = 2` or net-positive partial-load trade-offs) with proactive
  chest junk stowing.

## A change near the route is re-checked against the route's own steps (December 17)

- **A block change stops a walk only when a step it touches no longer holds.** The old rule stopped and replanned on
  any change within reach of a route node still ahead. With three bots building side by side that fired on every wall
  block a teammate set beside the corridor. Nov 3 Python (`navigation_segmented.py:860-880`) re-checked each queued step
  against fresh geometry and replanned only on a mismatch; Java now does the same with `RoutePlanner.holds`, which
  uses the search's own move generation, so a kept step is one the planner would plan again.
- **Edit steps, and steps past an edit still to make, are never read live.** They were planned over the edit overlay
  (a block broken or placed first), so live geometry can't confirm them; a change near one replans.
- **A change that frees a given-up edge or stand still replans**, since the new route may be shorter.
- Every check is logged as `route_change` (`kept`, `why`, `cells`, `from`) so live runs show how many stops were saved.

## Walk purpose and swept-stop detail are log fields, not inputs (December 17)

- **Purpose rides on the walk's rules.** The caller that decides to walk knows why, so `WalkRules.withPurpose` tags the
  rules it already hands the navigator; no op needs a new argument and the navigator needs no knowledge of jobs. The
  tag changes no planning or motor decision.
- **The swept stop logs its pose before anyone guesses at a fix.** All 109 3-bot swept stops were on one pond, across
  four different situations (wading, dry shore, dive, lily pad). Rather than widen the swept box by guesswork, the motor
  now names the refusing check and the body's state (`MotorStatus.detail`, log only, never read by a decision), so the
  fix targets the check that actually fires.

## Wading is a walk, diving needs the head under water (December 18)

- **Wading is not floating.** Python walked through 1-deep water (`water_movement.py`, `collision_geometry.wadeable`)
  and had no 3D dive. The Java dive (Dec 9) reused `submergedStance`, which also holds for a wading cell, so a bank step
  became a dive whose sweep needs open water where the bank is. The fix narrows what dives (`submerged && !wading`)
  instead of widening the dive sweep: a player walks out of a pond edge, and the walk sweep already admits water at the
  feet.

## The reach walk steps on slabs, and a way-out column must free the body (December 18)

- **One walk model for "shut in".** The route planner and the old Python (`collision_geometry.standable`, fractional
  surfaces) both walk a bottom slab; the reach walk flood (`WalkFlood`) only took floors topped at a cell bottom, so a
  body on a roof ridge flanked by slabs was judged marooned while it could walk off. The flood now walks any floor in the
  cell (`ReachWorld.walkable` / `floor`, `RouteGeometry.floorIn`) with a rise of at most one block. Stands to work from
  stay on whole-block floors: their eye height is reckoned from the cell bottom.
- **A column is checked by the same walk that called the body shut in.** `Egress.climb` accepted a column when its top
  stepped onto clear ground by geometry; it now also needs the reach walk, with the column placed, to find a way out
  (`Egress.frees`). A column that passes geometry but not the walk is not raised, so the shut-in test and the escape
  can no longer disagree and stack columns along a roof.

## What fell is picked up as a player would: in passing, when out of work, or before it despawns (December 18)

- **Work in reach comes before a drop.** In 3-bot `house-large` `20261218T061250090623Z` details, 39 pickup walks
  cost about 147 bot-seconds, almost all leaving work still in reach and walking back to it, some over the roof. A
  player keeps placing what is in reach and collects on the way, or once the job is done.
- **Three cases, one claim pool (`Fallen`).** Between cells, a drop within 4 blocks on the body's own level (±1) is
  taken before the walk to the next cell (`claimBetweenCells`). A body out of work goes for the nearest drop anywhere,
  then the next nearest (`claim` after `waiting`). A drop within 1200 ticks of despawning is fetched first, whatever
  else is in reach (`claimDue`). An IDLE that only made a scaffold plan is not out of work: it acts on the plan next
  tick.
- **The despawn clock is the drop's own.** `DropWatch.ticksLeft` uses the lifetime the mod reports, less the ticks
  since it was seen. With no reported lifetime it uses the server's despawn time from when the drop was first seen.
  Drops that never despawn, or that are not followed, have no deadline.
- **No drop is lost to the deferral.** The job and phase ends already wait for every watched drop, so a drop deferred
  past the last cell is still collected before the job ends. This matches Nov 3 Python, which picked up only after
  each cleanup round (`collect_drops`), not between breaks.

## Logging has a lab level and a live level; live drops per-tick detail only (December 18)

- **Why.** A 3-bot lab run writes about 217 MB raw. `policy_sample` is 89% of what is stored, and `observation` is
  another 8%. That detail is for finding the cause of a fault in the lab, not for live play.
- **`lab` keeps everything and is the default for every lab path.** `live` is the default for the play host. In live,
  Java builds no `policy_sample`, and Python writes one `observation` per 10 s and leaves out route, step and dig
  progress. Job lifecycle, failures, chat, deaths and errors are always written (`docs/LOGGING_LEVELS.md`).
- **The level changes what is written, never what a body does.** The awareness scan, in-memory events and the Java
  ring are unchanged; `/mcb status` still reads `route_progress` from the ring.
- **Raised per job or per bot without a restart.** A job tool takes `log: "lab"` and the bot goes back to its level
  when the job ends; the `log_level` tool and body op change one bot. This is how a live fault gets full detail.
## A walker leaves a standing teammate only the cells it does before the walk arrives (December 18)

- **Why.** Walks cancelled because a teammate standing at the target took its cells first. Leaving that teammate
  every cell it could reach was wrong: it does those cells only after its own nearer work, and trades for others'
  cells only when it has none left, so a whole dense wall waited on one body.
- **The rule is timed, not reach-based.** A cell is left to the standing teammate when its other work there ends
  before the walker could arrive (`Scout.peersTake`); otherwise both share the wall.

## One owner per body: the hub agenda, stops posted into the job's plan (December 18)

- **Why.** The guard, teammate hand-offs and a job's own work all wrote to one body, so every collision was a
  `body_conflict` and a hand-off could take a giver mid-cell. Design and review amendments: `docs/design/BODY_AGENDA_2026-12-18.md`.
- **Each body has one agenda, owned by the hub, and agendas tick before jobs.** The job's worker is the `Route`: it
  says whether it is busy, at a break or idle and gives the body back with `rejoin` to decide afresh. Everything
  else posts a stop (`give`, `take`, later meals, pickups, guard). Urgency is NOW, AT_BREAK, WHEN_IDLE; NOW preempts
  a lower running stop.
- **A plain walk is a break; placing, breaking, climbing and laying a foothold are not (A1).** A giver on a 20-block
  walk starts the hand-off within a few ticks. A walk dropped for a stop is abandoned, not a failure, and keeps its claims.
- **Preemption is no failure (A2).** `preempted:<kind>` and `partner:preempted:<kind>` never count toward a requester's
  second identical failure.
- **The giver always finishes its unit first; food meets at the giver, materials at a working builder (A3).** If one
  side is idle or waiting, that side walks.
- **A stop of at most 600 ticks keeps the claims; a longer one gives back what only this body held (A4).** The job
  renews its own claims while away. A drop thrown to a receiver is reserved for it, so no third body takes it.
- **The job sees a guarded `Body` view, not the raw body.** While a stop holds the body its actions fail
  `body_on_stop`; `cancel` is a no-op. Slice 1 covers build and gather and the teammate food hand-off; meals, pickups
  and the guard stay as they are until later slices.

## The next route is planned while this one is walked; one walk owns the plan (December 19)

- **Why.** Every partial route ended with the body standing still for the whole next search (the 10000-node limit,
  about 4 s), and any block heard far ahead of the route cancelled the motor though the route up to it still held.
  Python searched the next segment from the route's end while walking (`_start_prefetch`, parity matrix #49).
- **One thread of control.** The walk owns its plan. A search on the way is a plan the walk may take up at the end of
  its route, never a second walk; whatever replans the walk (a redirect, a failed order, a break) drops it, with the
  reason logged (`route_prefetch_dropped`). Nothing posts its own route into the motor.
- **No search on the way past an edit still to make.** The world past a block the walk will place or break is not the
  world the search reads, and the walk's own edits are never heard as changes.
- **Taken up only where it began, and only while its stands hold.** The body must stand on the route's end; a stand the
  search aimed at that has vanished drops it, a new stand does not (the next plan knows it).
- **A break past the motor's stretch is a cut, not a stop.** The motor walks on to the cut while the rest is planned;
  a break inside the stretch the motor holds still stops it, as before.
- **`plan_accepted` still means a search the body waits on.** A search on the way logs `route_prefetch_started` with
  the same fields; `search_caps` counts both.

## A teammate in the way is waited for, not taken for a block nobody can break (December 19)

- **Why.** With the GPS cut, followers walk on where they used to stop, and two bodies dug one 1-wide tunnel into a
  vein together. The one behind had its break refused twice with the other on the ray, gave the block up, found its
  side empty and left; the other left for its craft, and the job ended with a begun vein standing (parity matrix #50).
- **What a player does.** Waits a moment for the teammate to step aside, then breaks the block from where they stand.
  `MineBlocks` does the same: an `entity_in_way` refusal with a working teammate on the ray (`InTheWay`) sets the
  block aside until that teammate has left the cell they stood in, is done or gone, and the body waits there
  (`teammate_in_way`) once nothing else is in reach. It neither refuses nor gives the block up.
- **Fail fast still holds.** One budget of `TEAMMATE_WAIT` (200 ticks) per block. Two bodies never wait on each other
  (a teammate who waits on this body does not count as in the way). After the budget, and for a mob or anyone not of
  the job, the refusal goes the old way: another stance, then give up.

## The Python world memory is deleted; `sections` stays as a preset name (December 19, 2026, #75 slice 4, #77)

- **No map in Python.** Every walk, gather, build and site plan reads the live world in Java, so the sqlite world
  memory, its codec, pathing grid and the sections transport had no reader left. They are deleted with their tests,
  and the mod's `ServedTerrain`/`TerrainBatch`/`SectionScheduler` and `terrain_sections` go with them. No fallback and
  no toggle: `/policy` is a plain read of the latest snapshot.
- **Live questions use the live read.** A script or the multi-build start cell that needs to know what a cell holds
  calls `jobs_client.world_states` (one `region_dump`), not a cached map. A start cell is checked before the spawn,
  not after it.
- **The `sections` preset name stays** (run configs, dashboard and `config/stepc/awareness-sections-64*.json` use
  it). *Superseded the same day by chunk D2: the preset field is gone.* Removing or renaming it is a follow-up across run_config, the dashboard and the launch tests, not part of
  this slice.
- **`sections` scans no cells.** As first merged it sampled like `chunk`: about 32k cell maps every 5 ticks went
  into every snapshot and every `policy_sample` (4-6 MB each), read by nobody. Three bots filled the 4 GB heap in
  2.5 minutes (run `20261219T195851623572Z`, `OutOfMemoryError` in `BodyHub.respondJson`). `AwarenessConfig.scansCells()`
  is false for `sections`: the sensor records only the sample tick (`coverage.kind` `live_world`), and the radii
  bound the route reader and the entity sensor. `legacy`, `visible` and `chunk` still scan for the old harness.
- **Check scripts assert through Java ops.** The scaffold, vine-escape, wading, natural-ops and scaffold-challenge
  scripts send one `goto` through `jobs_client.walk` and read the result (`ok`, `placed`, `broken`, `damage`); the
  Python `walk_to_feet` wrapper and its `last_walk`/`edits_placed` bookkeeping are gone.

## The mod keeps the companion's state; the host only forwards (December 19)

- **Why.** The Python host decided a body's lifecycle: where to spawn, when to respawn, when to dress, what to queue.
  That is bot logic, and it lived in a process that can be down while the mod runs. Java is the target (nothing of it
  stays in Python, no fallback).
- **Decision.** Safe spot, spawn spot, respawn and the death line, dressing, the job queue and the defence settings live
  in the mod, saved in `mcb-companions.json` in the world (written atomically, a bad file moved aside). The host
  submits a job and watches `/jobs`; "next" is `when:"queue"` and "now" is `replace:true`, so one queue owns the order.
- **Kept in Python on purpose.** `silence_watch.py` (a diagnostic of the Python process; removed December 23) and the MCP and control layer
  (`mcb_mcp`, `companion_api`, `companion_fleet`, `companion_intents`, `companion_ingress`, `companion_service`).
- **Consequences.** The spawn lookup `spawn_point` (the lobby's world spawn) is asked on every start, so a lobby failure
  now blocks a start that has a saved position too. The old state and defence files are not migrated: the first start
  uses the world spawn and the defence settings come from `bot.json`. The Python build's block, gather and rebuild loop
  is gone because the Java build restocks itself inside the job.

## In-game markers are drawn from what the bodies publish (December 19, 2026)

- **Java publishes, Java draws.** Each body publishes the stance it heads for and the block it works on as vanilla tags
  on its player: `mcb_mark_stance=x,y,z` and `mcb_mark_block=x,y,z`. The source is the navigator's running walk
  (`Navigator.stance()`/`workBlock()`: the stance the route ends on or a `Near` centre, a `Reach` target or the nearest
  `ReachAny` target) or the running job op's `pos`/`table` (`OpRequest.workBlock`); a body working in place marks its own
  cell as the stance. `BodyHub.publishMarks` syncs the tags every tick (`BodyMarks.sync` touches no other tag). `NaturalRun`
  draws every online player's tags (`NaturalMarks`), so several bots each show their own ring and outline, and the session
  goal shows while nobody has a stance.
- **Tags, not a shared class.** mcb-lab and mcb-body stay independent mods (no dependency either way); each keeps its own
  few-line codec and both tests hold the same literal strings.
- **Python is the switch only.** `natural_markers` carries `show`; `goal`/`target` are gone from the wire. The harness
  sends it when `<run folder>/MARKERS` appears or goes (`companion_body.MarkerSwitch`). Run config schema 4.
- **Limit.** Only job bodies and walks publish; a raw bridge op sent outside a job (an admin `break_block`) marks nothing.

## Schematics are converted as they are; the converter stays lab tooling (December 19)

- **No swaps.** A schematic is converted block for block: no wood swapped for another, no water turned to air, no
  infested block turned plain. A block the game does not have (a mod's or a resource pack's) is reported to Marc
  rather than replaced, to be added on a later pass; the converter flags it `unknown_block` and counts no item for
  it. A rename the game itself made (`chain` to `iron_chain` in 1.21.9) is not a swap: the game upgrades the id when
  it loads the file, and the converter does the same against the pack and records it under `renamed`.
- **Water is built.** The bots fill a pool with sources as a player does. Since December 23 that is by bucket only
  (#102): two buckets make an endless source in the template's own basin, so ice and kelp would save nothing.
- **The converter stays in Python lab tooling** (`mclab schematic convert`). It reads the 82k-block mansion in about
  a second and the 3.7-million-cell dome in about 2 s, so speed is no reason to move it. Nothing new is added to it: a change it needs goes into a standalone
  tool (Java, or Rust if that measures faster) when one is wanted.

## Loom's merged Minecraft jar is trusted by name, not pinned (December 19)

- Loom builds `net.minecraft:minecraft-merged-*` on each machine from Mojang's client and server jars, which it checks
  against Mojang's version manifest. The merged zip is not byte-reproducible: a fresh checkout's copy has the same
  34,225 entries with the same CRCs as `D:\mcb`'s, but in another order and with other directory times. Its pinned
  sha256 (and the one `also-trust` added after an earlier miss) failed every new worktree's `mcb-body` build.
- `mcb-body` and `mcb-lab` `verification-metadata.xml` now trust that jar by file name under `net.minecraft`; its
  pom stays pinned, and so does every downloaded artifact.

## Redstone is tested in the real game (December 19)

- **Fabric GameTest in `mcb-lab`, not `SimWorld`.** Redstone timing, update order, quasi-connectivity and observer
  pulses are the game's own code; a model of them in `SimWorld` would be a second copy that drifts. Every redstone
  check (a schematic's circuits, an iron door opened from navigation, a design built on request) runs as a GameTest
  in a real server (#112). `SimWorld` keeps placement and navigation checks.
- **Designs come from a tested library, not invented circuits.** A bot asked for a machine (a door, a farm, a sorter)
  picks a design from a library whose every entry has a GameTest that builds it and runs it (#115). The knowledge
  model in `mcb-core` (#114) says what powers what so a bot can wire a design to its spot and read a circuit's state;
  it does not compose new circuits.
- **A circuit's states are checked after it runs.** A schematic records a running circuit: lamps `lit`, pistons
  `extended`, hoppers `enabled=false`, repeaters `locked`. Placement alone cannot produce those, and the build job
  compares them, so the build places the circuit unpowered (no wire or torch that sets it off mid-build), finishes,
  then lets it settle and checks the result against the schematic (#111). `power` stays ignored, as it already is.

## The October course harness is deleted; the lab world is built by mcb-lab (December 19, chunk D1)

- **Deleted, not ported.** The C1 course reset, episodes and causal pickup ledger, the G1 human reference recorder and
  its terrain fixtures, the knockback proof, the body's `limits: course` and the Python that drove them (`mclab
  course`, `mclab body`, `mclab experiments`, `mclab report`, `qualify`, `gates`, `courses`, `tactical`, `screening`,
  `navigation_runner` and the proof modules) go in one slice. Nothing in the companion, build, gather or arena work
  used them. Their results stay on disk; the G-gate documents were removed on Dec 22 (#97) and are in git history.
- **Q4 is gone.** The October gate requalify checked only the deleted harness, so the ladder is Q0–Q3. A change to
  `mcb-lab` runs the full Q2 battery plus `scripts/check-natural-reporting.py`.
- **The lab world is Java.** mcb-lab `LabWorld` builds the platform the courses stood on at server start, from
  `-Dmclab.origin` (`config/lab.json` `origin`), and writes a marker so it rebuilds only when the origin moves. This
  replaces the Python datapack generator and its `setup.ps1` step; a body spawned with no position stands where it
  did (990.5, 80, 988.5).
- **The bridge keeps one loud request budget.** `config/qualification.json` existed only for `request_budget`; it is
  the module constant `bridge.REQUEST_BUDGET` (400), and the companion host still sets `budget = None`.
- **Every atomic file swap waits out a scanner.** The slice's full pytest run failed once in
  `test_arena_roster`: `os.replace` raised WinError 5 while the mod build was running. Windows refuses to replace a
  file another process holds open without delete sharing, and Defender or the indexer opens a file that was just
  written. Four modules each had their own copy of a retry loop and five had none at all. All of them now go
  through `paths.replace_file`, which tries 40 times, 20 ms apart, and then raises.
- **Awareness presets are the next slice (D2).** `legacy`/`visible`/`chunk`, `PolicySensor.visible` and
  `awareness_check` are separate code and get their own branch.

## One awareness: the presets and the cell sensor are deleted (December 19, chunk D2)

- **No preset, not a renamed one.** With `legacy`, `visible` and `chunk` deleted, `sections` was the only preset
  left, so a name would choose between nothing. `body.awareness` is the standard profile itself (awareness schema 2:
  64 horizontal, 48 vertical, 64/64 entities, `visible`), the same record in Python (`Awareness()`) and Java
  (`AwarenessConfig.standard()`). `preset`, `update_interval_ticks` and `extra_scan_cells_per_update` are unknown
  keys; run config schema 5 refuses schema 4 by version, so an old file fails loudly instead of being read.
- **Every spawn gets the standard profile.** A spawn without `awareness` used to fall back to `legacy` (8/4 occluded
  cells). Now it gets the standard one, so the companion host, the check scripts and a bare `spawn` sense the same
  world. A non-carpet `natural_start` refuses `awareness` (`awareness_requires_carpet_body`): it has no body to apply
  it to.
- **The route reader does not occlude.** It reads the loaded cell inside the box; a cell in an unloaded chunk is
  unknown. Companion and build bodies (`sections`) already read it that way; the occluded reader was what `legacy`
  and `visible` bodies got, a leftover of the scored harness, where the contestant could not see through walls.
- **`sample_tick` moved.** `observation.awareness` is `{config, revision, sample_tick}`; the old `coverage`/`scope`
  blocks described a sensor that no longer exists. `companion_body.await_sampled_stream` reads the new place; old
  event logs stay readable because `event_log` treats `sample_tick` as volatile wherever it sits.
- **Deleted with it:** `AwarenessSensor`, `AwarenessVolume`, `SensorVerification`, `PolicySensor.visible`, the
  `sensor_check`, `awareness_check`, `command_proof` and `trace` ops (nothing called them), `ActionPackTraceMixin`,
  `CarpetBodyAdapter.commandProof`, `BodyHub.trace`, `visible_blocks` and `sensor_profile` in the observation, the
  `map_update` sample, `PolicyMapRecorder`, the `mclab awareness` CLI, the companion awareness suite and
  `config/stepc/*.json`.

## Arena slice 2: designs and plans in Java (December 20)

- **One validator, in Java, on every build.** The mod used to parse a plan and check bounds; the rules lived in Python and
  ran only in the lab. `PlanValidator` now judges every `arena_build` (design or file), so a hand-made plan file cannot
  place a roof the bot cannot reach. A bad plan is `bad_plan` with up to eight problems named.
- **The mod owns the lobby.** It builds it at start (arena instance only) and keeps its version in the world folder
  (`mcb_arena_lobby.json`), not the instance runtime folder, so a copied world keeps it. Python only asks and waits, so
  `companion.spawn: "lobby"` needs no lab-side build.
- **`arenas/*.json` stay, generated.** Offline readers (the dashboard's arena help, the lobby's map list) read them. They
  are written from the Java designs by a Gradle task and a unit test fails when they drift. Deleting them would have
  made those readers ask a running server for a description.
- **`mcplay arena plan` needs the mod.** It asks `arena_plan`, writes plan JSON only with `--out` and never over `arenas/`.
- **A kill is a death event, not a health read.** Carpet resets a fake player's health inside `die()`, so a kill counted
  by reading the target's health after a swing missed it. The mod's `AFTER_DEATH` hook credits the body whose player has
  the kill credit, so a kill counts once, whatever weapon dealt it.
- **A job hears its body's death before the body leaves.** `Job.died(bodyId, killedBy)` runs ahead of `leave`, and
  `job_body_gone` carries `died` and `killed_by`. A job that only saw the departure could not say what killed its body
  outside a fight. `ServerJobs` queues the death to the next tick, like a departure, and a death wins over a plain
  departure in the same tick.

## Kits and roles are the arena mod's; Python only asks (December 20, arena slice 1)

- **One rule table, three profiles.** Saved kits (`LIBRARY`), a raw give list (`GIVE_LIST`, the old `KitPolicy`) and a
  shipped role preset (`ROLE_PRESET`) share one catalog and validator and differ only in caps. The preset profile has
  no aggregate caps, because the shipped raid medic (192 arrows, 17 potions) was refused for humans and passed for
  bots under two separate tables. Spear enchantments are legal.
- **Reproducible randomness.** SplitMix64 seeded from the match `seed`; a respawn reroll seeds from SHA-256 of
  `seed:player:index`. Python's generator is not reproduced.
- **Validate all, then dress once.** A kit or role that breaks a rule refuses the start with the issue list before any
  player moves; humans and bots are dressed in the same step. A reroll that fails logs and restores the start snapshot.
- **No Python fallback for kits.** With the arena server down, kit routes answer 503 and the lobby lists no kits. The
  alternative (a Python copy of the rules) is the duplication the port removes.
- **Presets by name.** A role preset is a bundled name (`raid`, `raid-diamond`, `raid-iron`, `raid-mobility`), never a path.

## The mod owns the series, not Python (December 20, arena slice 3)

- **Why.** The mod already holds every match's tally and draws the match board and recap; Python only knew the series
  and sent two ops (`arena_board`, `arena_recap`) whose layout it had to keep in step with the mod's, with a second
  `fit` that mirrored `ArenaLogic.fit`. That is the "one renderer" decision of Nov 24 carried to its end.
- **Decision.** `arena_start`'s `series` is `{id, match, of}`; the mod keeps the record per id and draws the series
  board and the final table itself. The pure layout and sums live in `mcb-core/arena` (`core.arena.standings`),
  tested without a server. `arena_recap` is deleted. `arena_board` stays, for the lobby's sidebar, and takes sections
  the mod fits (one `fit`).
- **Rejected.** Keeping the sums in Python and sending numbers (a second place to keep in step, and the mod would
  still need the tallies for its own status); a series id the mod invents (the hunt names its results file with the
  same stamp, so the file and the record share a name).
- **Open.** A series Python abandons mid-way draws no final table (the mod cannot tell it from a pause).

## The lobby is drawn from its state, not from finished screens (December 20, arena slice 4)

- **Why.** Python sent whole menus per player, and the mod checked, cached and paged them: the menu format was a wire
  contract with its own validator, and a cached menu could be stale. The words belong with the code that draws them.
- **Decision.** `arena_lobby_view` carries `ArenaLobby.snapshot()` whole. The mod parses the fields it draws, words the
  screens in `mcb-core/arena` (`core.arena.lobby`, no Minecraft types), and works out from the change between two
  states what happens to the players (results open, menus close, gear goes, ready-again title).
- **The draft is the mod's.** A picker click changes nothing in the lobby, so it no longer makes a round trip. `saved`
  tells the mod when a save went through.
- **`arena_board` is gone.** The lobby's sidebar was its last caller.
- **Rejected.** A trimmed state written for the menu (a second format, thrown away in slice 5 when the mod owns the
  lobby); keeping the event diff in Python (it would have to move in slice 5 anyway, and two sides would track the
  last state).

## The mod owns the lobby; the companion host reports and is told (December 20, arena slice 5)

- **Why.** Every click went from the mod to Python and back before anything showed, and the lobby stopped when the host
  did. Two processes opened the same state file under a lock, and a server restart had to be detected to throw it away.
- **Decision.** `core.arena.lobby.Lobby` runs on the server thread. The companion host reports about its bots
  (`arena_lobby {do: fleet}`) and the answer is the work to do; an order repeats until a report says it is done. An event
  only wakes the host early.
- **In memory only.** A server restart starts a fresh lobby, as before.
- **Rejected.** One event per bot order (a lost event leaves a seat waiting for ever, and the event queue starts anew with
  the server); the mod starting bot processes itself (the fleet, its accounts and its limits live in the host); a state
  file (nothing would read it: a new server start resets the lobby).
- **Then open.** The match was still driven by `arena_hunt.py` in the companion host; slice 6 moved it (next entry).

## The mod plays the series; Python asks for it and writes the results file (December 21, arena slice 6)

- **Why.** The match loop polled the server once a second from Python and sent every step over the wire: a match died with
  the script or the companion host, a bot's restart after a respawn took a round trip, and the length was a wall clock.
- **Decision.** One op, `arena_series`, for every start: the dashboard, `arena-hunt.py`, `mcplay arena start` and the lobby.
  `core.arena.series` waits, dresses, starts, sends the bots and keeps the rows. The caller polls `status` for what is new.
- **Rows are pulled, not pushed.** Each row is asked for by number. An event ring can drop a row; a poll that comes late
  still gets it.
- **The captain asks for the match itself** on an event, on the arena and play servers alike. Before, the script pushed
  snapshots over HTTP (`/teams/match-snapshot`, removed), so a match nobody scripted had no captain.
- **What stays in Python.** Which names are bots and starting the missing ones (the fleet lives there), weapons written as
  combat trials, and the results file of a scripted series. (The lobby's own match needs none of it: next entry.)
- **Rejected.** Keeping `mcplay arena start` as a bare `arena_start` (a second way to start, without the ready wait and with
  bots standing idle); a series stored on disk (a restarted server has no match to go on with).

## The mod starts and plays the lobby's match (December 28)

- **Why.** The mod played the match, but the companion host had to ask for it: a game between two people needed a Python
  process that did nothing in it, and a host that died ended the match in the lobby while it went on in the arena.
- **Decision.** `LobbyMatch` takes the settings from the countdown to the results: it builds the arena if needed, starts a
  series of one match through the same `arena_series` desk as every other caller, and writes the record.
- **The lobby's loadouts are Java's (`Loadout`), the lab's trial kits stay Python's** (`combat_trial.kit`), since the trials
  are a lab tool. One recorded file (`golden/arena/loadouts.json`) holds both to the same items. The mob ladder's `E` and
  `I` kits are not loadouts: no lobby menu offers them.
- **Rejected.** A second way to start a match, past the series desk (two sets of rules for waiting, kits and ends); keeping
  the Python path as a fallback.

## Protected cells in a build's site (December 3, changed December 23)

Owner's call. The site is the footprint plus the margin (default 1), ground to roof height. A protected cell or somebody's
container anywhere in it fails the job (`site_blocked`) before a tree is cut or a cell cleared, naming each cell and what
is on it to whoever asked. It means the build was ordered in the wrong place, so the person who ordered it decides.

- **Rejected: going round one in the margin** (the December 3 plan). A build that quietly works around something hides
  that it was put in the wrong place.
- **Bedrock and other blocks nothing breaks** do not stop it up front: the rest of the site is prepared first, as before.

## Special items a build needs (December 23)

Owner's call. An item with data of its own (a name, an enchantment, a banner's pattern, a pot's sherds) is the owner's to
supply or to add later. The build names them when it starts, uses the ones the chests hold, builds everything else, and
ends `DONE` with a list of what is left and where. A plain block never stands in for a special one: the cell stays empty.

- **Rejected: failing or waiting for them.** One named sword would hold up a mansion.
- **For later, if ever:** bots making some of them (a banner at a loom, a name at an anvil).

## The mace is an opener on a wind-charge launch, never a ledge hunt (December 18)

- **Decision.** The bot swings the mace only for the first blow after a self-launch (a wind charge thrown at its own feet
  while jumping; an elytra dive is the next lift), then swaps to the quickest held sword or axe to finish. It never walks to
  a ledge, never pillars up, and never waits on a perch for a smash. `Lift` is `WIND` or, under a low ceiling, `WIND_STAND`; `Perches`,
  `Perch`, `Lift.LEDGE` and the perch search in `Scenes` are deleted.
- **Why.** Marc's rule: a player does not walk to a ledge or build a pillar to smash one mob, because two axe crits on the
  ground are faster. The mace earns its place only when a launch is nearly free: a wind charge in the bag turns flat ground
  into a fall. `Tactics` takes the opener only when opener plus finisher kills sooner than the ground kill, so a strong
  sword still wins its own fights.
- **No charges, no smash; ceiling and friends checked.** Without a charge the fight is plain melee (no fallback walk to a
  ledge). The planner checks headroom for the rise and refuses when a teammate is within 3.5 blocks of the impact. The same
  scene builder serves `AttackJob`, `Guard`, `Defender` and `GuardLayer`, so a defending bot smashes too (abilities are
  always on).
- **The launch is measured, not estimated (December 21).** The model reads one committed table
  (`knowledge/measured/wind_lift-26.3.json`), written by `scripts/combat-trial.py --measure wind-lift --repeat 20`: 6.07
  blocks from a stand, 12.09 with a jump, no spread. The throw goes one tick before the jump; a throw at the top of the
  jump is the worst of them (3.9 blocks).
- **Launch from where the body can come down on the mob, not from anywhere.** From more than about six blocks the drift
  covers the way only if the mob keeps walking in; one that stops is missed. So a body that cannot step on in time waits for the mob
  rather than launching from afar.

## A wind charge pushes only where walking away does not do (December 21)

- **Decision.** The bot throws a charge at a creeper only when it cannot run out of the blast in time, and at any other foe
  only when the computed flight ends it (void, lava, a deadly fall). The body decides this, not the tactic plan.
- **Why.** On open ground a player backs off from a creeper and keeps the charge; a push there also throws the creeper out of the
  fight. Whether a push pays hangs on the fuse's tick and the cells under the flight, which only the body sees.
- **The flight is computed, not a radius.** The design said "a foe within 2 blocks of a drop". A pushed mob flies about 5 blocks,
  so the body flies the push through the real blocks and throws only when the outcome is sure.


## Powder snow: a floor with boots, a way out without (December 21)

- Powder snow stays a hazard for a body without leather boots, but a body already inside it plans out (its cells read as open), so a fall into it is never a dead end. With leather boots it is a plain floor. No caps or bans: the planner just sees the real shape.
- Freeze is tracked (`Frost`) and any leather piece makes the body immune, as in the game.

### Block movement effects live in their own class (Dec 21, issue #118)

- **Decision.** The block rules sit in `BlockEffects`, not in `PlayerPhysics`; the physics calls five hooks (ground push, after-move factor, jump factor, bounce, settle) so parallel movement slices touch different files.
- **Honey shape.** Honey is a 14 x 15 x 14 box in `VanillaShapes`; as a full cube a wall-hugging body could never overlap the cell that triggers the slide.
- **Unloaded cells.** A cell with no loaded block counts as no block (the effect tables refuse null keys), which keeps a body held on unknown terrain unchanged.

### Powder snow live trial (December 21)

- Recorded live and replayed exact. The freeze counter is the one rule not read from the game code: +2 on a tick that reaches another powder snow cell while already inside (fits all 80 recorded ticks). Recorder scenes start from a bare body (`bare` kit flag) and put back every placed block, so scenes cannot leak into each other.

### Simulator poses (December 21)

- **Pose follows the space.** The simulator chooses crouch or crawl from which box fits at the end of each tick, not from a scripted flag alone, so a script walking under a slab behaves as the game would.

### Combat lifts: a technique is live-checked before a bot may choose it (December 22)

- **Decision.** Each new lift (Riptide, elytra dive, spear Lunge, glide boost) is a body technique first, with a pure logic class and test, then a live check on its own server (`scripts/check-combat-lifts.py`: a hit that lands, a miss survived, a refusal). Only then does the choice layer price it.
- **Wings.** The glide opens by asking the player to start fall flying while it falls (`DiveTask.openWings`), because the jump key is held in mid air so a ladder is climbed the moment it is reached (parity rows 89, 93). The adapter is not changed.
- **Glide boost.** A single wind charge behind the body gains almost nothing; the move is a chain of three, so it is priced as a chain.
- **Glide escape.** The bots choose the glide boost only as an escape (threat in melee range, health at the floor, open sky, wings, wind charges and a rocket), ahead of the ender pearl. It is not used for chasing yet. The pricing is one pure method (`Glides.escape`) so the rule is easy to change. A rocket is required because the takeoff has no other climb: without one the first live run died in the husk's reach (`glide_lost`).
- **Pearl close.** The pearl gap-closer is a body technique first (refusals named, 8-block minimum gain, 4-block standoff, safe landing). The live check against a moving foe that fights back passed, so `AttackJob` now chooses it for a far foe through `Pearls.close` (pearl held, 16-block minimum, health above the floor after the 5 damage, 20 ticks saved); a refused hop walks, and no second throw for 200 ticks.

### A body in a solid block digs or walks out (December 22)

A body whose head or feet sit in a solid block suffocates, and no motor moved it. `EntombedLogic` now decides: walk through an open side if one is within reach, else dig, head cell first, then the feet cell, then onward. It is always on and runs only when the body is idle (no route, task or order), so it never fights a plan. No retry cap: each tick re-decides from the world. There was no Python precedent (parity matrix row 97).

### Enchantments are priced from what a player could see (December 22)

A bot prices its own gear's enchantments exactly (Sharpness, Smite, Bane, Fire Aspect, Power, Flame, Impaling vs aquatic mobs, Feather Falling and Protection in falls). A foe's armor is read only from the glint: each glinting piece counts as Protection IV, four pieces at most (`Armor.ASSUMED_PER_PIECE`), never the real level. Crossbow enchantments, Punch, Knockback, Infinity and Channeling stay unpriced until a live run shows they change a choice.

### Boss fights: Wither won 8 of 9 started fights (December 22), Ender Dragon won 4 of 4 (December 23)

**Latest:** one bot with kit E on Hard won 8 of the 9 fights that started (trial `20261222T220010Z`, details in `IMPLEMENTED.md`). A boss kill stands even if the winner then dies, but the death is reported in the row. A recheck won 4 of 4 with no deaths, slower because it now uses the bow first (trial `20261222T231439Z`). The earlier losses below are kept as the reason for the changes.

The first live Wither trials (crew 2, kit E, pit scene, `20261222T185745Z` and `20261222T191328Z`) won 0 of the rows that ran. The event log shows the bots standing about 5 blocks from the Wither (inside skull range) in a pit only about 15 wide, sniping at well under the bow's rate, losing 11 to 16 hearts to skulls, then dying; one death fell out of the pit and the body then respawned below the world, so later rows were refused `body_not_ready`. A boss fight that drops below 75% health now breaks off, backs away, heals and rejoins (`AttackJob.recoverFromBoss`), and the pit has a bedrock floor. Not fixed yet: keep-distance geometry for the pit, counting arrow damage as hits, and resetting the body after a death. 

The Ender Dragon is fought on the real End island, with the game's own pillars, crystals, endermen and dragon; nothing is built for it. One bot with kit E on Hard won 4 of 4 (trial `20261223T081602Z`, details in `IMPLEMENTED.md`). What the lost fights before it decided:

- The crystals go first, the two caged ones included: the dragon heals from any that is left. A low shot cannot clear the tallest pillar's rim, so that one is shot with a high arc.
- With the crystals down the bot fights from within 30 blocks of the island's middle. By the rim the dragon is seldom in bow range, and a knock ends in the void.
- Breath clouds cost a walk 40 ticks a step (`Crowd.CLOUD_COST`). They are a cost and not a wall, so a bot whose only way leads through one still goes.
- A body already in fire is let out of it. Walking into fire stays unsafe.
- `ender_dragon` stays `never_engage` in self-defence. Only an ordered `boss` attack takes it on.

### Arena abilities: fight budget, water, back-off (December 22)

The attack-op fight clock does not run out while a Riptide launch or dive is in flight (the budget was 60 ticks; a launch alone costs more). Water is allowed in sealed arena pools and rain counts as wet for Riptide. A spear bot does not back off between hits: measured worse (stone 67% to 20%). Pearls and glides stay gated by fight state, not by holding the item.

### Contents and signs are part of the build file (December 23)

The Python converter writes them ([#106](https://github.com/marcmontecalvo/mcb/issues/106) asks for it there), as an exception to "nothing new in the converter": it is
the only reader of schematics. The Java job does the rest. A slot counts as filled once it was seen to hold its items, and is
not refilled when a hopper or furnace moves them on. Hoppers are filled last.

### What hangs and stands belongs to its cell (December 23)

A frame, painting, armor stand or minecart is work on its cell, so claims, fetching and setting aside are those of the other
work ([#109](https://github.com/marcmontecalvo/mcb/issues/109)). It goes up last. A painting with another picture than drawn is
recorded and left: the game draws it at random, and knocking it down until it fits is a loop. A cart seen on its rail
is done, since it may roll away. A lid, a lit furnace or a hopper's redstone beside a cell is no reason to try again what failed there.

### Trees are grown, about as they are drawn (December 23)

Marc: a tree in a schematic need not match, broad strokes do, and it may depend on the build. So the choice is made per build, when
its schematic is imported: by default (`--trees grown`) the converter lists the trees that look like the game's own and the survival
crew grows each from a sapling with bone meal ([#108](https://github.com/marcmontecalvo/mcb/issues/108)); `--trees drawn` has every log and leaf copied.
The blocks in the file stay as drawn either way. The creative builder always copies: for it that is quicker than growing. A
tree somebody shaped by hand is always copied. What nobody sees of a plant (its age, which piece is the tip) never makes it wrong.

### A team's rules run in the Java fight, spread out by default (December 23)

The squad's rules are back, in `Squad` ([#88](https://github.com/marcmontecalvo/mcb/issues/88)). Three things differ from the Python version because its own raids
showed them to cost more than they gave: bots spread over the foes unless the captain says otherwise, nobody is held near a leader,
and a bot learns of a dying mate while it fights instead of ending its fight to look. The medic plays only when a match names the role.

### The lancer lunges in and draws a sword (December 23)

With only a spear it lost all 14 of its duels with the skirmisher, so its kit has an iron sword too. With the sword alone it won 9 of 10
but never touched the spear. It now opens on a player with one Lunge jab and fights on with the sword: 9 wins in 20. **That is weaker
than the sword alone, and kept on purpose:** the swap leaves the sword uncharged beside the foe, but the kit exists to show the lunge.
Against mobs the lunge opens only when it costs no extra swing (`Tactics.lungeFirst`). To fight for the best result instead, drop the
player exception in that rule.

### Creative has its own builder (December 23)

A creative body flies, places for free and breaks at once, so most of the survival builder is in its way. Patches to that builder
were tried first and dropped. `creative_build` is written from scratch in `mcb-core/creative` and the survival builder is as it was.
One body builds. The first live run missed one door: with one side wall up the game picks the hinge, so a door now waits for its walls.

### A creative crew shares one plan and keeps nothing (December 23)

Marc asked for 2, then 5 or 10 creative bodies on one build, without taking over the survival crew's code. There is one job with one
list of what is left, and no roles or claims to keep in step: each layer is cut into equal compact pieces from where the bodies
are, again and again. So a body can join or leave at any tick, and a restart needs nothing about the split. Two choices were
measured on the mansion with ten bodies. Layer by layer over the whole site they spent nine tenths of their time flying, so a wide site is
built plot by plot, and twice as fast. Buried and free-hanging cells used to wait until everybody was idle and then went one by one;
now idle bodies do them while the others build. Bodies are kept apart by owning the air ahead of them, not by lanes or heights.

### A creative body does what a player could, and wastes none of it (December 23)

Marc: 20 clicks a second are fine, faster movement is not, and a body that stands somewhere places all it can reach from there and goes on placing
while it moves. So clicks stay at one a tick, flight keeps to the game's speeds (climbing was too fast and was slowed), and reach is a creative player's.
The time was saved in what a body does between clicks: ten on the live tower spent 54% of the first hour flying. Two ideas gave nothing measurable and were
dropped: leaving a detour to a body much nearer to it, and not counting on neighbours nobody can place.

### A saved build holds only what the world does not show (December 23)

A build that outlives the server could save its whole state or look at the world again. It looks again: a saved copy of the built cells
would go stale the moment a person or a creeper changed one, and would grow with the build. The record is written with the world save, so a
crash takes both back to the same moment. Bodies are kept by name, since a body's id lasts one session, and the wait has no deadline: a
bot that is away for a week is no failure. It is asked for in the request (`survives_restart`), since a lab run's arena is wiped under it.

### A template keeps numbers, and air is not left out of it (December 23, #104)

The issue asked for job state only for cells that are not air. Air cells stay numbered instead: a wrong block in one has to be found, and
a byte for its verdict costs less than a second way to look cells up. Everything worked out from a state is kept per state, of which a
template has some hundred, and sets of cells are bits over their box (`FixedCells`), shared by walks, gathers and finished builds.

### A plain hill is left out of a schematic (December 23)

Marc: the base is the goal, and plain terrain is not worth the time unless it is part of the design. So the converter leaves a whole hill
out by itself and says so, and `--ground keep` builds it. Ground is told by thickness, not by block alone, or stone walls would go with
the hill. The cells are left as they are, not turned to air: air would dig the ground away that the base is set into.
The trees of the hill go with it: without it 60 of the dome's hung in the air. What somebody built on the hill stays where it was drawn,
also where that leaves it hanging.

### The air of a site is kept as a map (December 23)

A creative crew asks all the time whether a spot is open, whether a block would shut something in, and what is the nearest flight.
Each question was a search of its own, cut off after some thousand cells, and an answer cut off was taken for "open": right on a house, wrong
in the dome's cellars, where bodies flew to cells nobody could get at. `Spaces` keeps which air hangs together, in sections of 8 blocks, and reads
only the sections that changed. A cell without a stand is remembered (`Hopeless`) until something near it changes.

### The bots chat in the mod, and their tools stay behind the host's gate (December 23, #141)

Everything that decides moved to Java: who a line is for, stop words, turns, wording, the model call. What a tool may do is decided by
`Host.call`, which MCP, the HTTP API and `/mcb` share, so the mod asks for a tool with an event and gets its answer back over `/chat`. A
second copy of the intents and their permission check in Java would be two places to keep the same. The cost is up to a quarter second per
tool call (the host's poll), small beside the model. A stop word needs no host: the mod stops the body's jobs itself. The profiles, prompt and allowlist
stay the host's files and are sent whole when they change, so the mod reads no config of its own and holds no key: it is told the name of
an environment variable. A bot chats only after the host has set it up, and there is no fallback in Python.

### Orders are decided in the mod (December 28)

This replaces "their tools stay behind the host's gate" above. The intents and their permission check are still in one place, now
`mcb-core/orders`: the reason to keep them in Python was not to have two copies, and moving them whole leaves one. `/mcb` and chat work while the
Python host is down, a chat model's tool runs in the tick it is asked for, and a player gets the answer to a command as the reply to it.
The mod reads config/companion.json itself (the supervisor passes the path) and keeps the records of the jobs, so a job has one id
everywhere and a build keeps its own over a restart. An order that is refused, a mistyped template for one, no longer ends what the
bot was doing: the job is made before the old one is let go. Who may do what is as it was. That includes `/mcb stop`, which any player
may use: the mod always stopped the bot before Python looked at who asked.

### The Atom chat model thinks a little (December 23)

`atom-qwen-chat` is Qwen4-35B-A3B on vLLM at port 8000 and needs no key. It answers 400 to `enable_thinking: false`, so the
setting is `reasoning_effort`. With `none` it claimed an action without calling the tool in 9 of 60 orders that had no tool
calls in their history; with `low` in 0 of 60, at about the same speed.

### A cornered bot fights, or goes on working (December 24, #147)

Running stays the first choice of a bot with no weapon. A tool is not counted as a weapon, or every miner would pick fights with a
pickaxe. It is what a player uses once running has not worked. "Has not worked" is measured, not counted in tries: less than 2 blocks
gained on the mob. The health floor gives way only to a last stand in a corner that cannot be dug into, since nothing else is left there.

### The world eater is put up by commands (December 26)

It is no device of the bots: it needs minecarts, blocks in mid-air and some 3,000 blocks at once, and what it does cannot be undone. Its drawing lives in a script, which also writes the file for its GameTest. The rule "no flying machines" was for the piston doors only.

In the Nether (December 30) it digs for ancient debris, which no TNT breaks. It starts in the open space of a cavern and not on the roof, since bedrock is in the way there, and lava falls down the line because water dries up. Bots sent after the debris go only for
what has an open side (`seen_only`): the search of a gather job knows ore through rock, and in a hole that sent them into the walls for veins outside it while what they stood under was left hanging.

### Bots on a team are peers; there is no captain (December 28, #126)

Eight bots chased one player in a line, and they did worse with the Python captain than without. The captain, a language
model that set a strategy every few seconds, is gone and nothing takes its place. A bot works out its own side of the player from what
all of them see, so there is nothing to send, wait for or lose. What was worth keeping of it was that a person could call out to the
team, and that needs no model: `TeamWord` reads whole-line calls and every bot of the side acts in the same tick. A line that is not
wholly a call stays talk for a bot's own model, so "focus on the door, Alex" orders nobody about.

### Minecraft 26.4.1, not 26.4 (December 29)

Loader, Fabric API and Carpet all have a build for 26.4.1, the newest patch, so nothing had to wait. What the move changed is in
[MINECRAFT_26.4.md](MINECRAFT_26.4.md). Every movement scene was recorded again and the simulator was corrected until it replayed all 220
exactly, rather than keeping old recordings with a wider tolerance: a planner that trusts the simulator needs the game it runs on. The 26.3 data
pack is gone, because two packs would let a test pass on the wrong game. The two reference pages with 26.3 in their names stay: what they say was
checked against the new code, and the differences are listed on the new page.

### Ore on the way is what a player would see and pass (December 29, #65)

The rule was "ore passed on the way is taken". It was built narrower in two ways. Only ore with an open face counts, since a player does not know
of ore inside the rock. And once a body has left its work for a vein, only ore as near to that place counts: live, each vein
showed the next one, and a body that had found its iron came back to it two minutes later. Ore passed at the very end is still taken, so an
order can finish a little later than its last block; `grab_ores: false` turns that off.

### Large-house speed: what did not help (December 29, #58)

Judged by `SpreadTest`: house-large from eight start positions, one bot and three, since the start alone moves a run by a third. From the
levelled site to the last scaffold three bots take 53% of one bot's ticks in the simulator.

- **Kept: the details are picked from the whole house.** The best stand of all zones, not of the zone that ranks first: 18% fewer ticks for
  one bot in the details and clean-up, 17% for three. The same for the structure made one bot 10 to 15% slower, so the walls still go up wing by wing.
- **Scaffold columns up the outside where the walk up is long** (24 to 50 steps): no gain for three bots, 2 to 4% either way for one.
- **Furnishing finished rooms while the roof goes up,** by bots with nothing else to do: 6 to 17% slower for three bots, 10% for one. The
  structure ended 800 to 1,500 ticks later, more than the details after it got shorter.
- **Leaving a walking teammate the cells it is going to reach:** no gain (2 to 4% slower).
- **Other weights** for how many blocks a stand is worth, for zones others hold and for the smallest share of a layer: none better.
- **Sending a body that waits to where the next work opens:** the structure took as long (4,959 ticks against 4,955), the details 23% longer. Three bots
  took 58% of one bot's time against 54%.
- **Whole floors instead of parts of the ground for the details,** so that each bot carries its floor's items and stays on it: 24% longer details for
  three bots, 58% of one bot's time, and one of the eight builds left a scaffold standing.

**Where the limit is** (simulator, mean of eight starts, bot-ticks from the levelled site to the last scaffold):

| | One bot | Three bots together | More |
|---|---|---|---|
| Walking | 11,029 | 16,570 | 5,541 |
| Placing, breaking, chests, eating | 2,092 | 2,151 | 59 |
| Waiting | 102 | 2,531 | 2,429 |
| Share of one bot's time | 100% | 54% | |

- A third needs three bots that together walk no further than one does and never wait. Without the waiting they would take 47%; with one bot's walking and the
  waiting they have, 40%.
- **Walking.** Each bot has to get up to each floor itself: 28 climbs of three blocks and more in the structure for three bots, 20 for one, at some 140
  ticks each. A layer cut in three is also done from more stands: 153 walks on one level against 116, each a sixth longer.
- **Waiting.** In 95% of it, everything that can be placed now is a teammate's, who is walking to it or carries what it takes. A layer of this house is small (21 by 14), and its last
  blocks are too few for three.
- **It is real distance.** In 270 live walks of one bot it stood still for 5% of the time.

**Measured again on December 30.** Two rules made for sites 170 blocks wide had also slowed small houses down. Cells out of reach are looked at less and
less often: on a small site now only from the eighth time on (never at all sent a bot round for ever at the 6x6 piston door). And only on a wide one every part of the site is looked at before a trip to the chests. `SpreadTest`, mean of eight starts:

| | December 29 | December 30, before | after |
|---|---|---|---|
| One bot | 12,636 ticks | 15,733 | 12,789 |
| Three bots | 7,393 | 7,904 | 7,222 |
| Three of one | 59% | 50% | 56% |

Live the same evening, once each, all 1,227 blocks right: one bot 914 s of building, three 521 s, 57% (December 29: 966 and 527 s, 55%). #58 is closed with
that. The details are what three bots gain least on: 235 s against 259 s.

## A full raid (December 29, #82)

- **A totem comes up at low health instead of being held all the time.** The off hand has one place, and the shield is worth more while
  the body is healthy. The line follows the armor worn.
- **Kits still carry no totem beside a shield** (the kit check refuses it). The bots take theirs from the evokers they kill.
- **Vexes are passed over only while an evoker lives and their blow is a scratch.** In iron they still come first when they are in the face.
- **Eating is judged by the armor worn, and a vex by the pace measured** (one hit in 40 ticks each) instead of the pace of a walker.
- **The count of bots is the lever for the last wave.** Three bots stop at 10 or 11 waves through three rounds of fixes; a fourth won
  at the first try, with no change to the code.

## The base is where its chests are (December 29, #80)

- **No list of base chests is kept.** The chests round the base's place are the store, whoever put them there, and the crew's memory says what they
  hold. A list would have to be mended whenever a person moves a chest.
- **First fit, not sorted.** Filling the nearest first costs no extra walk. Sorting by item can come when somebody misses it.
- **What is remembered is a place, not blocks.** Python kept every block it saw. One record for 16 blocks is enough to walk to, and 32 a kind keep the
  file small.
- **A known place comes before exploring, also one further off than the search goes.** A player who knows of a wood walks to it.
- **A bot stores only when it is told to.** Whoever asks a bot for 16 logs usually wants them handed over.

## Big builds in survival (December 29, #105)

- **What the crew knows of the site may be 100 ticks old.** One map of the walks for all, made again at most that often, instead of a search for
  each body and each far cell. A walk that has been built over since fails as any walk does; a cell that has come into reach is found by the body
  itself. With exact answers the bots of the mansion stood thinking for up to 80% of their time.
- **A place with no way out is remembered, not looked into again.** Only a block that changes beside it makes the crew look, from that block on.
- **The parts stay cut by all the work left.** Cutting them by the work that is ready (twice tried in the simulator, 70,000 and 73,000 blocks into
  the mansion) was no faster: what is ready then is a few dozen cells anywhere on the site.
- **Boxes stay where they were set down.** Whoever handed them out knows best where they go next.
- **More scaffolding does not help.** With 1,200 more in the chests the same stretch went no faster.
- **On a wide site nothing waits for a cell nobody can reach.** On a small one it does: with the same rule there a 6x6 piston door was built
  round a missing part and took itself apart. Dig-ins are for wide sites for the same reason.

## A lone spear (December 30, #82)

- **It charges, runs off and charges again.** Jabbing in the crowd took three zombies 17 seconds; the passes take six, unhurt.
- **It does not run from archers.** They shoot it in the back. It stays on them and jumps at the touch.
- **It steps back from an archer that is too near, and does not jab it.** Jabs held it for 35 ticks at a time, 1.7 damage each, with two archers shooting.
- **At its health floor it finishes the last archer** when one charge does it. Running, it was shot in the back at that archer's last 2 health.
- **It hands no fight to the bow that it wins itself.** With both, mobs that press in get the spear, archers the bow.
- **It holds the point up until a touch would hurt.** The game's own contacts were logged: 24 of 56 at two skeletons came too slow and spent the charge.
- **No sidestep before an arrow.** Tried as a skeleton's bow came to full draw: 23 of 25 won with it and 21 of 25 without, arrow damage 11.7 and
  12.7 with a spread of 3.9. That is no clear gain, so it was taken out.
- **Several fast mobs are hit at a sprint and run from** (`PushPass`), with a sword or axe. A plain hit holds one off for less time than a sword takes to charge.
- **A mob just fought is a threat to 22 blocks, not 12.** Otherwise the bot's own run ended the fight with a vindicator 14 blocks off, and at a limit
  of 16 with one 18 off. Past that it is let go, as a zombie lost at 24 blocks is.
- **A run off begins on the ground.** A jump from a standstill keeps that slow pace for its whole length. Three or four steps first take the bot about
  a third of a block farther by the time a sword is charged, and that is the room a second vindicator had closed.
- **A charged sword or axe lets a fast mob take the last steps.** Running into the blow left the body sliding toward the ones beside it: among three side
  by side the nearest then came within 2.1 blocks, and two blows of 7.7 landed in some fights. From a stand it is 2.4 or more.
- **A run bends round a mob that falls behind, but not with two at the heels** (a spear: not with three). Bending always, a sword or axe was hit in
  4 of 23 fights against three; bending never, a spear left the third alive in 4 of 10.
- **A body reports its real move to the game**, for all of them: a spear's damage, and whether a sword sweeps, hang on it.

## The Nether (December 30)

- **A portal is no part of a walk's plan.** A walk plans in one dimension; the job above it goes from portal to portal. So every walk keeps out of
  portals unless it is told to go in, and one that starts inside steps out first.
- **What the game did is remembered, not what the formula says.** A portal leads where it once took a body. The eight-to-one rule only picks between portals.
- **Where a portal leads is worked out before it is built.** To build, look where one comes out, and build again would cost a player's hour and leaves
  portals about. The game's rule is simple enough to ask of every place beforehand.
- **The corner of a frame is a plain block.** The row on top has nothing else to be placed against. A full frame would take four obsidian more.
- **A frame shuts nobody in** (`BuildOptions.setIn`). A house closes round its builder, so a builder with no way out leaves before it goes on. In a cave a
  portal's builder dug its way out of the cave, saw nothing of the frame from there and gave up. It came in by itself, and its next walk leads it out.
- **The bot walks to the very front of the spot before the build begins.** From a few steps off, a frame that goes into solid rock has no cell to be seen.
- **Over nothing the walk lays the floor, not the build.** A walk leans over an edge to place the next block; a builder places only what it sees from a
  stand it has.
- **The portal the game makes on the way is kept only if it is of use.** It may lead to neither end of a tower, for the game looks 16 blocks round in the
  Nether and 128 in the Overworld, which is not the same distance both ways. Then the bot builds one where it belongs, for 10 obsidian more.
- **The game's own portal comes down last,** when the one that takes its place is lit: until then it is the way home.
- **Hitting a fireball back belongs to the body, not to a fight.** It has to happen on a bridge too, and takes one tick.
- **A neutral mob is a threat when it is after any player,** not only the bot itself: the bots share one view of the world, and a friend would help too.

## The way up a tall build: scaffolding and boxes, no portals and no bubble column (December 30)

Asked for the live tower (273 blocks high): what gets a crew from the boxes on the ground to the floor it builds?

| Way | What is known of it |
|---|---|
| Scaffolding | 0.12 blocks a tick up and 0.15 down: 140 blocks in 58 s and 47 s. In use: `Lifts`, and every tower |
| Nether portals | bottom to top of a tower, 140 blocks, live: 8 of 8, 131 to 216 s with the building of all four. A crossing alone takes 7 to 8 s. Estimated, not measured: 20 to 25 s a trip once they stand. The order works between y 32 and 110 when the two ends differ in height only, and the tower stands on y -60 |
| Bubble column | not measured live. Estimated from the game's speeds: 10 s for 140 blocks. Takes soul sand, walls and a water source in every cell. The planner keeps out of bubble columns as a hazard (FLD-04) |

- **The trips are what costs, not the climb.** With the floor 40 blocks up, climbing in columns was 3% of the crew's time. With it 60 blocks up,
  26 trips to the ground in 18 minutes took far more, most of them for a block or two.
- **So nobody has to go down.** The boxes go up with the work, food and rare blocks among them (`Haul`), and a bag is packed for what goes in next
  (`Supplies.worthTheWay`). In the first four minutes after that there was one trip to the ground, and time spent down there fell from 18% to 2%.
- **A faster lift would save what is left of that,** a few percent, and it would have to be moved up with every floor. It is worth another look
  if the trips come back higher up.
