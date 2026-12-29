# Architecture

How MCB is put together, and the rules that code in it follows. Read this before you change a planner, a motor,
a job, or the bridge between the mod and Python. What works today is in [STATUS.md](STATUS.md); the reasons behind
the rules are in [DECISIONS.md](DECISIONS.md).

## Who does what

**Java plans and acts. Python asks.** Everything a bot does in the world is decided and carried out in the mod, every
tick. Python sends an objective, such as "walk there" or "build this", and watches for the result.

| Part | Runs | Contains |
|---|---|---|
| `mcb-core/` | inside the mod | Plain Java 25 units with the bot logic. No Minecraft types |
| `mcb-body/` | on the server | The Fabric mod. Bundles the core units and connects them to the live world, the player body and HTTP |
| `mcb-lab/` | on the lab server | Kits, resets, scoring and courses |
| `src/mclab/`, `scripts/` | outside the server | The companion host, the MCP and HTTP APIs, and the lab tooling |

Python keeps only these jobs:

- **Host and APIs:** `companion_host.py`, `companion_session.py`, `companion_orders.py` (its line to the mod's order desk),
  `companion_chat.py` (the bots' chat profiles), `companion_api.py`, `mcb_mcp.py`. They put the bots in and pass orders on;
  who may order what, and what an order means, is the mod's.
- **Job clients:** `jobs_client.py` and `job_driver.py` start Java jobs and watch them.
- **Lab tooling:** server control, launch records, batteries, digests, pruning and the dashboard.
- **Build inputs:** templates and schematics (`build_plan.py`, `schematic.py`), checkpoints and views.

There is no Python planner, motor, gatherer or builder. When logic moves to Java, the Python version and its tests are
deleted in the same change. A call into removed Python fails loudly; there is never a fallback.

## The core units

A unit may use only the units listed for it, and there are no cycles. `mcb-core/<unit>/build.gradle` enforces this.
Each unit with an `API.md` documents its public classes there.

| Unit | Uses | Contains |
|---|---|---|
| `base` | none | World view and change feed, the `Body` port, `Goal`, `WalkRules`, `JobHub`, `ClaimTable`, `StallWatch`, and `GamePack` (items, blocks and recipes from the knowledge pack) |
| `route` | base | `RoutePlanner`, `TerrainPlanner`, `RouteMotor`, movement geometry, fall damage and breath |
| `reach` | base, route | Where a body can stand to break, place or use a block, and line of sight |
| `nav` | base, route, reach | `Navigator`: plans, follows, replans, edits and decides arrival |
| `trees` | base | Finding and describing trees |
| `supply` | base, reach | `SupplyLedger`, fetching, crafting, stations and stowing |
| `building` | base, reach, supply, trees | Build order and site rules, `BuildBoard`, the build job |
| `creative` | base, reach | A creative body's own builder: flying, placing, filler and digging ([CREATIVE_BUILDING.md](CREATIVE_BUILDING.md)) |
| `gather` | base, reach, supply, trees | The shared work pool and the gather job |
| `combat` | base, route, reach | `TeamBook`, `TargetPicker` and the fight deciders |
| `companion` | base, combat, reach | Attack, follow and other companion jobs |
| `arena` | base | Arena rules |
| `orders` | none | Who may order a bot what, each order as a job, its record and its answers ([API](../mcb-core/orders/API.md)) |
| `chat` | none | The bots' chat: who a line is for, stop words, the model's turns, what a bot says |
| `sim` | nav | A simulated world for tests. Never in the mod jar |
| `golden` | none | Reference files that tests compare against |

Packages start with `com.vulpine.mcb.core`. Classes that moved out of the mod keep `com.vulpine.mcb.body`, and the
building unit's package is `com.vulpine.mcb.core.build`.

## Contracts

### Time and randomness

- Core code advances when it is ticked. It starts no threads, never blocks, and takes game time from the caller.
- The same inputs give the same result. Anything random takes a seed.
- Planning is spread over ticks so that a search never freezes the server: a walk holds one plan at a time and
  advances it once per tick within `PlanBudget`. That deadline is the one use of the real clock.
- The mod's tick order is: body heads, inbox, world changes, jobs, walks, body tails.

### World

- `WorldView.state(cell)` returns the block state as text, or null when the cell is not loaded. It reads the live
  world. Bots keep no private copy of nearby blocks, and Python uploads no map.
- **Unknown is not air.** The motor and the builder never treat an unknown cell as air or as support. The planner may
  cross unknown space at a penalty.
- `WorldChanges` reports each block change, whoever made it. Shared records such as `BuildBoard` are updated from it.

### Body

- `Body` is the only way core code acts. Each action returns an `Action` that is running, done or failed, with a
  reason. A body does one action at a time.
- `Body.goTo(Goal, WalkRules)` is the only way a job walks. The goal says where to stand, what to be near or what to
  reach, and the navigator decides when the body has arrived.
- **A walk's rules only add.** `WalkRules` carries protected cells, costly cells, doors to keep shut, reserved items
  and a no-fall-damage flag, for that walk alone. No rule switches an ability off.
- `RouteMotor` follows the route and never plans or edits. `StepMotor` carries out one planned edit.
- Inside the mod, a route step ends as `done`, `edits_ready` or `needs_replan`. After `edits_ready` the navigator
  checks the new geometry before it moves on. Python sees only `goto_done` or `goto_failed`, and never replans.

### Jobs

- `JobHub` runs every job. A body is in at most one job. If a job throws, that job fails with `job_error` and the
  others continue. When a job ends, its watches and claims are released.
- Bots share work through the one `ClaimTable`. Claims are short and renewed on progress, so a bot that stops working
  gives its work back. The world decides what is finished, not the claim.
- `SupplyLedger` holds what the shared containers contain and what is reserved.
- A wrong block inside a template cell is corrected. A block outside the template is left alone and reported, unless
  it breaks a site rule.

### Choices and stops

- **Choices are costs, not switches.** Price an action instead of forbidding it. To gain height, scaffolding comes
  before generic blocks, and dirt or cobble is the last resort ([SCAFFOLDING.md](SCAFFOLDING.md)).
- **Stall rule.** A bot may stand still for 5 seconds or more only while it breaks, places or crafts. `StallWatch`
  reports anything else.
- A search that hits its node cap close to the goal is a bug. List them with `python -m mclab.search_caps RUN`.

## The bridge

Python talks to the mod over local HTTP. The main operations are:

| Purpose | Operation |
|---|---|
| Walk | `goto`, which ends as `goto_done` or `goto_failed` |
| Jobs | `job_start`, `job_join`, `job_leave`, `job_cancel`; `GET /jobs` to watch |
| Orders to a companion | `POST /order`; `order` events |
| Teams | `team_set`; `GET /teams` |
| State | `GET /state` |

Read `/state` to look at a bot. Never poll `/policy` and discard the answer: a batch served there counts as delivered
and is not sent again. The wire format is in [BRIDGE_PROTOCOL.md](BRIDGE_PROTOCOL.md), and every operation is in
[BODY_ACTION_OPS.md](BODY_ACTION_OPS.md).

## Working in the Java code

- Put each idea in one place, in the lowest unit that needs it. Keep classes under about 400 lines, and keep
  `BodyRuntime` to thin delegation.
- Tests are JUnit 5 in the unit's `src/test/java`. Shared fixtures (`MemoryWorld`, `ScriptedBody`, `Golden`) are in
  `base/src/testFixtures`. `check` fails a package below 80% line coverage. `route` is exempt until its
  older tests move out of `mcb-body`.
- Update the unit's `API.md` in the same change.
- When you port something, port the behaviour and its tests, not the lines. For a Java fault, first look up how the
  old Python handled the case, and record it in
  [the parity matrix](migration/FIX_PARITY_MATRIX_2026-12-07.md).
- To check one unit, use the `JAVA_HOME` and `GRADLE_USER_HOME` that `scripts/build-mod.ps1` sets:

```powershell
mcb-core/gradlew.bat -p mcb-core :nav:check
```

- To judge a planner decision, reproduce it as a Java fixture (skill `mcb-planner-ab`). The navigator plans on the
  live world, which no log records, so a decision cannot be replayed from a log.
- A new jar needs a new qualification before its runs count. Never pool runs from different versions into one score.

To test a build from a known point, resume a checkpoint with `scripts/run-build.py --resume <file>` instead of
gathering again. How runs are logged, compared and pruned is in [LAB_OPERATIONS.md](LAB_OPERATIONS.md) and
[DATA_RETENTION.md](DATA_RETENTION.md).
