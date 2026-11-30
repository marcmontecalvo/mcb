# MCB — Architecture Contracts & Detailed Working Rules (On-Demand)

Read this before modifying route/terrain planners, motors, companion runners, or opening large files (`companion_body.py`, `gather_runner.py`, `RoutePlanner.java`).

## Architecture Contracts

- **Java plans, Python asks.** Route and terrain planning run in the mod (`mcb-core/route`):
  - `RoutePlanner.java` (tick costs, Baritone-style search, swim/gap/ladder/water landing, unknown-space exits, edit edges)
  - `TerrainPlanner.java` (rolling forecast; edits live only in branches)
  - There is no Python planner, motor or control loop (deleted Nov 30, `docs/migration/py_nav_delete_plan.md`). The Java navigator in `mcb-core/nav` owns plan, follow, replan, edits and arrival; Python sends one `goto` per walk (`src/mclab/body_walk.py`). The goldens under `mcb-core/golden/` are the reference. Python never replans: a walk that ends early is a `goto_failed` with its outcome.
  - **Core units (`mcb-core/`, plain Java, no Minecraft types; spec `docs/migration/ARCHITECTURE.md`).** `base` (world view and change feed, `Body` port with `Vitals`, `FurnaceOrder` and `WalkRules`, `Goal` including `near`, `JobHub` with its job factories and the one `ClaimTable`, `StallWatch`, and the game's item, block and recipe table in `item`) <- `route` (planner, motor, geometry) <- `reach` (where a body can stand to break, place or use a block) <- `nav` (the navigator). `supply` (materials ledger, fetch, crafting, stations, stowing) sits on `base` and `reach`; `building` (build order and rules, `BuildJob`) on `base`, `reach` and `supply`. `sim` is test-only and never goes into the mod jar. `mcb-body` bundles the other units and adds the live world adapter, `LiveBody`, job ops and the `goto` op. Mod tick order: body heads, inbox, world changes, jobs, walks, body tails.
- **Target: task logic in Java too (Nov 29, DECISIONS "Target architecture").** Build, gather, site-prep and cleanup logic move into the mod as they are touched: port the whole unit with its tests, then delete the Python version in the same change. Python keeps the LLM captain and chat, the lab, and the MCP and control APIs. A call into a superseded Python path is a bug, never a fallback.
- **A walk's rules only add.** `Body.goTo(Goal, WalkRules)` is the one way a job walks; `WalkRules` carries protected cells, costly cells, doors kept shut, reserved items and a no-fall-damage flag, for that walk alone. There is no ability switch. The `goto` op's `policy` is the same five things.
- **The mod drives every tick (D10).** Python sends an objective (`goto`). The navigator plans it; `RouteMotor` follows the route (no planner, no edits), `StepMotor` executes one bounded planned edit, `BodyRuntime` is the bridge. Courses and scoring live in `mcb-lab`.
- **Follower outcomes.** Inside the mod a route or gap ends `done`, an edit ends `edits_ready` (not a committed move: the navigator confirms the new geometry, then hands over the next step), and failure is `needs_replan`: the navigator plans again. Python sees only the end of the walk (`goto_done` / `goto_failed`).
- **Unknown cells** are never treated as air or support by the motor or build planning; the planner may cross unknown space at a penalty (D3). The navigator reads the live world; Python uploads no map.
- **Companion layers.** `gather_plan` / `build_plan` are pure planners; `gather_runner` / `build_runner` execute against `GatherBody` / `BuildBody` protocols; `companion_body.py` is the real adapter over `Bridge` (fakes: `gather_fake.py`); `companion_jobs.build_job` gathers, then builds. Ops: `docs/BODY_ACTION_OPS.md`.
- **Movement & placement choices are costs, not switches.** Prefer pricing an action over hard-disabling it. For vertical assist, scaffolding comes before generic blocks (dirt/cobble priced as last resort; `docs/SCAFFOLDING.md`).
- **Stall rule.** Standing still ≥ 5 s is allowed only while breaking, placing, or crafting (`progress_watch.py`, battery idle analysis). A node-cap hit near the goal is a bug (`python -m mclab.search_caps RUN`).
- **CodeGraph before full reads:** Before reading `companion_body.py` (97 KB), `gather_runner.py`, or `RoutePlanner.java` in full, run `codegraph explore "<symbol>"`.

## Detailed Lab & Replay Rules

- **Swimming:** Implemented in planner and body; status per item in §5 of `docs/NAVIGATION_DIRECTION_2026-10-28.md`.
- **Data retention & pruning:** Git is the record of code; `results/` is working data, not an archive. `mclab.prune` deletes old raw logs automatically when every arena session ends (`python -m mclab.prune [--apply]` for a full pass; `MCLAB_NO_PRUNE=1` disables). To keep a run's logs, cite its id in `docs/`. Policy: `docs/DATA_RETENTION.md`.
- **Digests & comparisons:** Every build/gather run writes `digest.json`; compare attempts with `mclab runs [KEY]` (`mclab runs backfill` for older folders). Never pool earlier configurations into a new denominator; native changes require source-bound requalification before legacy scored admission.
- **Resuming builds:** Do not rerun gathering to test a build from a known point — restore `results/companion/<run>/checkpoints/NNNN.json` or `final.json` via `run-build.py --resume <file>`.
- **Judging a planner decision:** the navigator plans on the live world, which no log records, so a decision is reproduced as a Java fixture (skill `mcb-planner-ab`), not replayed from terrain batches.
