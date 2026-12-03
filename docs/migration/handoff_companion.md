# Handoff: companion jobs in Java (branch `t3/companion-jobs-java`)

Read first: `companion_port_spec.md` (2 = reply shapes, 4 = fleet and queue, 7 = steps), `mcb-core/companion/API.md`,
`docs/BODY_ACTION_OPS.md` "Job ops". Based on main ff2fa19 plus `t3/sim-real-world-green` (917ccef).

## Done
- eddb376: `Body.redirect(goal)` turns a running walk (nav `Walks`, sim, mod); base port `world/Players`.
- 25db4ce: unit `mcb-core/companion` (`GotoJob`, `FollowJob`, `Target`, `Walker`); in `settings.gradle` and `CORE_UNITS`.
- 4e8185d: base `JobQueue`, `JobHub.replace` and `JobHub.stop`.
- 04d226b: mod: `LivePlayers`, kinds registered in `BodyHub`, ops `job_stop` and `job_start {when, replace}`, queued jobs in
  `/jobs`, `dimension` defaults to the first body's, `/mcb stop` stops companions only (below).
- 6b998ba: simulator: scripted people walk, jump, fly, teleport, log out and change dimension; scenarios for follow (water,
  ladder, door, two followers), goto a place and a player, stop mid-walk and mid-edit.
- Python: `companion_java.run_job` (start a job on one body, look, read its snapshot, say what changed);
  `jobs_client.stop_job`; `Session.goto/follow/halt` use them. `follow.py`, `FOLLOW_*`, `Session._seen`,
  `CompanionBody.go_to` and their tests are gone. MCP and HTTP API are unchanged.
- `scripts/check-companion-jobs.py`: live check, **never run**.
- For the switch: a `build` that ends `blocked` with no chest reports its `shortfall` (it was empty), and `gather` takes
  32768 `protected_cells` (as many as the largest template; it was 1024).
- No walk cuts or builds in cells another running job owns: `WalkRules.others`, a live predicate over
  `JobHub.ownedByOther`, asked by the planner (`EditPolicy.others`, `CutRule`) and by the navigator before and during every
  edit step (`Following`, reason `cells_taken`). Goto and follow (`OwnedCellsSimTest`), the `goto` op (`Walks`), the walks
  of a gather job (gather `OwnedWalksTest`) and of a build job (building `OwnedWalksTest`, through `Crew.walkRules`) all
  ask it. A job's own cells are never another's, so bodies of one job and two builds side by side walk freely.

## Left, in order
1. Live: `scripts/check-companion-jobs.py` (cases in its docstring; `--only` picks some).
2. Live-qualify gather and build through the companion (`Session.gather`, `Session.build`). `companion_jobs.py` and
   `gather_runner.py` stay for the lab scripts (spec step 4); container memory (`_flush`, `gather_state`,
   `hydrate_containers`) stays for the defence's weapon pickup (step 8).
3. Step 8: combat in Java. Then the Host worker's own queue, `PlaceGraph.put_connection/route` (only tests call them) and
   the interim `Session` go. Java's queue (`when:"queue"`) exists and the Host does not use it yet.

## Decisions taken (why)
- Follow starts a walk one block past the distance and the navigator ends it: otherwise a body starts for every
  step of the player. Accepted; spec 3.2 says so now.
- A goal that moved turns the walk by `redirect` after max(2 blocks, a quarter of the way left), not by cancel and start:
  in the simulator the body does not stand still while it replans. Accepted; spec 3.2 says so now.
- `job_stop` ends a body's direct op too; `job_start replace:true` only its jobs. A stop means everything.
- A queued job whose body is not ready waits; any other start error ends it FAILED (`job_dequeued`), so it has a snapshot.
- Host `_execute` and `_defend` call `session.halt()` = `job_stop` + `release`. After a defence the intent runs again as a
  new Java job, with the last place the player was seen as its hint.
- Python's `_stand_y` column search for a goto position is not ported: radius 2 reaches two blocks up and down.
- Gather and build: the Java `build` kind fetches only from a chest, so `Session.build` alternates: build; `blocked` with
  a shortfall → Java `gather` of it, with the template's cells protected; build again with the scaffolds of the last one.
  It ends when a gather brings nothing more. The Python chest memory is no longer used for builds.

## Traps
- A gather of a bill larger than the pack does not overfill it: it ends `missing` / `inventory_full` with the pack full
  (`BillLargerThanPackTest`), and `Session.build` builds and gathers again. `GatherJob.rules()` makes the walk rules
  (with up to 32768 protected cells) once, and again only when its chest, table or furnaces change.
- A build that runs again after a defence, with no origin given, takes its origin from the feet anew (as before).
- `JobPayload.cell` takes whole numbers only. `Session._hint` floors the asker's position; a raw position is `bad_request`.
- Job ids must be new (`job_exists` covers the last 64 finished), so `run_job` makes one per run.
- Snapshot `stage` of a queued job is not there yet: its `status` is QUEUED.
- `ownedByOther(jobId, dimension, cell)` is asked with a dimension: a build in the Nether keeps nothing of the overworld.
  A job started with no world feed (`start(Job, bodies)`) has no dimension and answers for every one.
- A build whose only way to its chest leads through another job's cells does not cut through: the fetch is
  unreachable and the build ends `blocked` / `fetch_unreachable`, as for any chest it cannot reach. It does not wait for
  the other job to end. **Superseded by the owner's December 2 decision** ([../DECISIONS.md](../DECISIONS.md) "Another
  job's cells and finished builds on the way"): it waits and retries (built Dec 3 for builds).
- The `goto` op's live wiring (`Walks.handle`) needs a server; `verifyServerJobs` checks `ServerJobs.ownedByOther`.
- When the only way leads through a running job's cells, goto ends `unreachable` and follow tries again each second.
- `/mcb stop` reaches companions only (bodies spawned with `companion: true`): bare with one companion, `/mcb stop <name>`,
  `/mcb stop all`. With several, bare stops none and lists them. A lab job is stopped from the lab page.
- A "stop" said in chat still reaches every companion that hears it.

## Tests
JaCoCo gate 80% per package is met. Python (`coverage run`): `companion_java.py` and `jobs_client.py` 100%,
`companion_session.py` 97%.
