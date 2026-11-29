# Handoff for Neon — house-large build-travel work, 2026-11-20

## Origin

This continues from handoff `C:\Users\marcm\.claude\handoffs\48e76e17-121e-440c-8939-b3af38073f4f.md` (session `48e76e17-121e-440c-8939-b3af38073f4f`, thread `a8da8c50-cc8f-4a13-a622-6f229b42bba7`, "Server World Wipe Diagnosis").

**Goal (unchanged):** cut the long pauses and roof travel in the house-large build (seed 31415926, 1227 blocks) from the 3555 s (~59 min) baseline toward 10–15 min, no regressions, root-cause fixes only (never disable an ability to hide a symptom).

**State at handoff start:** worktree `D:/mcb-wt/build-travel`, branch `fix/build-travel` on main `bdd32d0` (PR #4 merged). Commits `fa8402e`, `63675b5`, `fbc497e`, `848a692`, `55ab14c`, `150088a`, `adb77e1` (server-equivalent `place_sight`, cover-ranked stances, state-aware stance choice, fill fixes, plan-set deltas, reclaim-only-when-short). Best measured run so far: 56:27 (`150088a`). The `adb77e1` live run had died with the previous session — no result. Pending from that handoff: rerun `adb77e1`, compare digest, then PR + docs; and an unclear user prompt "staleguard test".

## How today went, in order

1. **Resumed; the world was wiped** because the `adb77e1` inspect run's cleanup never completed. Its result dir existed: 59:32, 1225/1230 cells. Structure fell 28:16 → 20:07 (the stance/placement fixes worked) but details rose 13:46 → 24:27.
2. **Root cause of the biggest stall:** the bot ran out of scaffolding (supply chest holds exactly 64 for a 1227-block house), fell back to dirt pillars, and Python's `prepare_pillar` pre-check refused every such plan — **733 silent refusals**, a 311 s up-and-down on one column. Fixed in `a55dfa1`: the pre-check now follows Java `StepMotor`'s exit contract, and refusals are logged as `terrain_step_refused`. Suite 1845, Q2 live checks 7/7.
3. **Live observation while the next house-large run built** (user watching in-game): the bot tore down a scaffolding column and built a second one beside it instead of extending the first column's top sideways; it also towered up to a solid ceiling with a bookshelf in hand instead of taking the stairs; it climbed a tree to glaze windows from outside because the balcony pots were sealed in behind the glass. Fixes + features in `5bb4812`:
   - **Scaffold bridges** — straight, L and U runs within scaffold distance 6, extended by clicking the run's top face (`bp.bridge_cells`, `PlacementLogic.scaffoldRun`, `docs/BRIDGE_PROTOCOL.md`).
   - **Tower headroom** — a tower is only offered when its top leaves room for the head (a hole in the ceiling counts).
   - **Glazing order** — glass/panes/bars wait while a decoration within two layers and reach is still open.
   - **Build markers** — `run-build.py --show-markers`, toggleable live via `<run>/MARKERS` file; goal marker + path particles for courses and builds.
   - **Scaffold challenges** — 8 courses (climb, descend, reach-out, bridge, bridge-l, bridge-u, span, stairs), bot or human on a normal client, scored and restored by the lab kit.
   - Run `20261120T141244368734Z` finished: **51:28** (was 58:46), 1227/1227 placed. Remaining buckets: ~1318 s of long walks round walls (stance picked by straight-line distance), indoor leftover dirt/scaffolding blocking stances, 66 near-goal search-cap hits, slow scaffold descents, build decisions not logged.
4. **Neon review round 1** of `5bb4812` (requested by the user; brief at `…\scratchpad\review_brief.md`). Every finding was checked against the code; accepted ones fixed in `e029b74`: glazing held-pane blocking a ready detail (with `ready_now`/`glazing_held`/`todo_open`, avoiding the reviewer's deadlock), course geometry hardened (roofed 10-deep pits, walled, scaffolding-only kit, `span` removed as unenforceable, probe-based course check, `home` restore, always stop/restore in human mode), Java `EditPolicy.solidSupply` (never plan a solid place with no solid held), dirt-tower last-jump clearance matching `RoutePlanner.pillar`, dropped bridges wait for the fall and collect their scaffolding, markers resend changes made while hidden. Two findings were rejected at the time (heartbeat on bodyless waits; scaffold direct-place reach) — both were later found to be real and fixed (below). Suite 1911, Java checks green.
5. **Neon review round 2** of `e029b74`, fired in parallel with the lab tests per the user's instruction. Meanwhile the first live challenge run exposed a course-design bug (roof at y=3 left no rise from the pad — matching Neon's finding): raised to y=4 on 3-high fences, test added; challenges then 6/7. Round 2 found six real problems, all fixed in `49defd6` (details in the verbatim report below, incl. the two round-1 rejections). 1942 Python tests, Java checks green, quick suite 10/10, challenges 6/7 with each bot bridge at its minimum piece count (6, 5, 6) and confirmed still standing.
6. **Now:** a house-large `--inspect` run is going on `49defd6` (started 17:56Z, world stays up at `127.0.0.1:25575`); the session then hit provider rate limits, so its result hasn't been read yet.

## Commits this thread (on `fix/build-travel`, stacked on `adb77e1`)

- `a55dfa1` — pillar pre-check follows StepMotor's exit contract; refused edits logged
- `5bb4812` — scaffold bridges, tower headroom, glazing order, build markers, scaffold challenges
- `e029b74` — review findings: glazing, scaffold courses, solid supply, markers
- `49defd6` — second review + first live challenge run fixes (bridge standing check, heartbeats, scaffold reach check, solid-only reserve, course restore of body cells, roof height)

## User's interjections and where each landed

| Observation / instruction (paraphrased) | Outcome |
|---|---|
| Bot built a second scaffold column beside the first; it should extend the top sideways; scaffolding spans 6, so 13 end-to-end incl. base | Bridge planner in `5bb4812`; straight/L/U runs, min-piece check live |
| L- and U-shape bridges must be leveraged too | Implemented and tested (`bridge-l`, `bridge-u` courses pass) |
| Scaffold test courses, basic + advanced, joinable by a human client, visible goal marker + path trail like the old green/red particles | 8 challenges, `--subject human --player <name>`, markers + goal display, `--show-markers` |
| Toggleable plan/path particles during builds too | `run-build.py --show-markers` + live `<run>/MARKERS` toggle |
| Bookshelf-in-hand towered to a solid ceiling instead of taking stairs (holes in ceilings are fine) | `tower_cells` headroom rule; hopper fallback was the actual trigger |
| Climbed a tree to glaze from outside instead of breaking the leftover dirt/scaffold inside the balcony and glazing from inside | Root cause was build order (window closed before pots) → glazing waits for nearby details; **indoor leftover clearing still open** |
| 2–3 broken scaffolding items left on the ground — not critical, fix later | Noted; `49defd6` makes dropped bridges collect their scaffolding; not yet live-verified |
| Dig into all inefficiencies and keep going | 51:28 run analyzed into buckets (walks, leftovers, cap hits, descents, logging) — walk-distance ranking is the biggest open one |
| Run the lab tests in parallel with the second review | Done: quick suite 10/10, challenges 6/7 |

## Current status (verbatim from the working session's last report)

> The labs are done and the house-large run has started.
>
> - **Quick check suite:** passed 10 of 10 on the new mod.
> - **Scaffold challenges:** 6 of 7 pass. The bot built each bridge with the fewest pieces possible (6, 5 and 6), and the new check confirmed each one was still standing.
>   - **Descend** is the one failure. Getting down the shaft means dropping scaffolding in so it stacks up from the floor, and the bot has no move for that yet.
>   - **Climb and reach-out** both pass, but each hits the route-search limit first. That's the same climbing-search problem behind most of the limit hits in the last house-large run, and these courses now reproduce it in about 5 seconds.
> - **House-large build:** running with `--inspect` on the latest commit (49defd6). I'll tell you when it reaches inspection, with the run folder and timings compared to the last 51:28 run. The world will stay open at `127.0.0.1:25575`.
>
> Neon's second review came back with six real problems; all are fixed and committed:
> - **Window panes:** a held-back pane could send the bot off to the chests while the pot it was waiting for sat in its inventory, ready to place.
> - **Bridge courses:**
>   - A person could skip the bridge-l bridge with a sprint jump, or jump the last gap on bridge-u.
>   - A bridge course now passes only if a scaffolding bridge is still standing from the pad to the island.
>   - The course roof was one block too low. I'd already found that from the bot's live run.
> - **Course restore:** scaffolding left on the start cell survived into the next course.
> - **Heartbeat:** I was wrong to reject this. With a person or Baritone instead of the bot, every heartbeat goes to the bot side and gets rejected, twice a second.
> - **Scaffold placing:** I was wrong here too. The bot sent scaffolding placements to the server from any distance; they now get the same reach check as other blocks.
> - **Block reserve:** the reserve also held back scaffolding, so a bot holding only scaffolding couldn't place anything. The reserve is 0 today, so nothing was hitting this yet.
>
> I'm not acting on one point. With a pot low down, the window can be glazed from the top instead of the bottom, but that never seals anything off or deadlocks.

## Open items / what a review should look at

1. **House-large run on `49defd6`** — result not yet read (rate-limit interruption). Compare vs 51:28: total, phases, `terrain_step_refused` count, long stops, cap hits.
2. **Descend** — planner has no "drop scaffolding down a shaft" move; ROADMAP item.
3. **Climbing search-cap hits** — reproduce cheaply via `climb`/`reach-out` courses (~5 s each); same root as most near-goal cap hits in house runs.
4. **Walk-distance stance ranking** — biggest remaining time bucket (~1318 s/run): next stance chosen by straight-line distance sends the bot round walls; rank by walking distance or inside-floor/outside zones.
5. **Indoor leftovers** — broken dirt/scaffolding inside the house blocks indoor stances (part of the tree-climb story); price breaking own leftovers or sweep on area completion.
6. **Scaffolding supply decision — user has not answered:** keep 1 stack (64) for the whole house, or raise the supply? The shortage is what forced the dirt-pillar fallback that `a55dfa1` fixed.
7. **"staleguard test"** — pending prompt from the original handoff, still unclarified; no stale-stance test exists in `tests/` yet.
8. **Deferred:** D-c — Java rise heuristic treats wall tops as free height (4000-node pillar cap); log build decisions (item 5 of the time analysis); nearest-first cleanup.
9. **PR + merge to main** once the `49defd6` (or successor) run is clean; docs (`ROADMAP.md`, `IMPLEMENTED.md`, `SCAFFOLDING.md`) have been kept updated on-branch.

## Repro / verification notes for this environment

- Worktree `D:/mcb-wt/build-travel`; `uv run --locked pytest` (1942), `ruff check`; Java: gradle checks for `mcb-body` + `mcb-lab`, needs `JAVA_HOME=D:\mcb\runtime\toolchains\jdk\jdk-25.0.4.1+1`.
- Live: `uv run --locked mclab server status/start`; build: `uv run --locked python scripts/run-build.py --start -24 64 56 --supply --seed 31415926 --build tests/fixtures/schematics/house-large.build.json [--inspect]`; challenges: `uv run --locked python scripts/check-scaffold-challenges.py [--subject human --player <name>] [--level basic]`.
- Mod must be rebuilt/installed after Java changes (server stop → install → start); `results/` and `runtime/` are gitignored (glob skips them).
