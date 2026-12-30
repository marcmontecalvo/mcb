# companion API (`com.vulpine.mcb.core.companion`, project `:companion`)

Five job kinds for bodies (`goto`, `follow`, `give`, `portal` and `attack`) plus `GuardLayer` (idle/between-job auto-defence). Everything listed is implemented and tested
(unit tests with scripted bodies and players, and simulator scenarios in `sim`). No live check has run yet:
`scripts/check-companion-jobs.py`.

## Creating (host side)
```java
hub.register(GotoJob.KIND, GotoJob.factory(players, places, gates));
hub.register(FollowJob.KIND, FollowJob.factory(players, gates));
hub.register(GiveJob.KIND, GiveJob.factory(players, places, gates, GamePack.vanilla()::tag));
hub.register(PortalJob.KIND, PortalJob.factory(players, places, gates)); // with gates.with(new Gates.Yard(worlds, buildJobs, standing)), else nobody builds one
// gates = Gates.of(portalBook, dimension -> worlds.feed(dimension)): the portals known and what is loaded of each dimension; Gates.none(feed) for one dimension only
```
`Players` (base, `world/Players`) is the host's port: `find(name)` is anyone online by name (case does not matter), and
`body(id)` a body of the host, both with name, dimension, position and `onGround`. The mod implements it over the server's
player list, the simulator over its scripted people.

## Payloads
| Kind | Payload |
|---|---|
| `goto` | `{target: {pos:[x,y,z]} or {player:name} or {place:name}, radius?: 0..32 (2), hint?: [x,y,z]}` |
| `follow` | `{player, distance?: 2..8 (4), hint?: [x,y,z]}` |
| `give` | `{player, item, count?, hint?}`; one body, `item` may be a `#tag`; all it has without a count |
| `portal` | `{at?: {pos:[x,y,z], dimension?} or {place:name}, to?: the same}`; one body |

`hint` (whole numbers) is where a player nobody has seen yet says they are. Bad payloads are refused as `bad_request`.

## Who is seen
A player is seen within 64 blocks of one of the job's bodies, in that body's dimension; what one body sees all of them
know. Out of sight, offline or elsewhere, the last place seen (first of all the hint) is the goal. A jump does not move
the goal: in the air the last supported place counts, and after a second there, the ground under the player.

## What they do
- **goto** walks every body to within `radius`, and after a player who moves. DONE when all arrived. A body that has no
  way there makes the job FAILED with the navigator's reason once the others are done walking.
- A `{place: name}` target is looked up in the `PlaceBook` (see `PlaceBook.find`) for the job's first body, in the job's
  dimension, when the job first ticks: the body's own `home` or `death` (filed under what `PlaceBook.owners` makes of its id: its name in the game), else the place every body shares. A name that is
  not there makes the job FAILED with reason `unknown_place` and the detail
  `I don't know a place called 'x'; known: a, b`.
- **follow** keeps each body within `distance` of the player, every further body one block more, so two do not stand in
  each other's way. A body starts walking more than one block past its distance; the walk ends at the distance. A failed
  walk is tried again a second later, for as long as the job runs. Follow ends on cancel, or with a reason below.
- **give** walks to the player as `goto` does and throws them the items (`Body.drop`). FAILED with `nothing_to_give`, the walk's reason or the
  throw's; `given` in the snapshot is what was thrown.
- **portal** builds and lights a nether portal at `at` (beside the body without it) and sees to it that it leads to `to` and back: see the class. It runs
  the build job on its own body, in whichever dimension that is in (`Abroad`). FAILED with `too_far_to_link`, `short_of_materials`, `no_spot`,
  `portal_in_the_way`, `build_failed` (with the cell and what kept the body from it), `not_lit` or `leads_elsewhere`.
- A moving goal turns the running walk (`Body.redirect`) once it has moved 2 blocks or a quarter of the way left,
  whichever is more: the body walks on while the new route is planned.
- A dead body is left out until it stands again or leaves the job. Every ability is on.
- Walks neither cut nor build in cells another running job owns in the same dimension (`JobHub.ownedByOther`, asked with
  `JobContext.dimension()` at every plan and every edit as `WalkRules.others`): they go round them, and through them again once that job has ended. Walking through is free.

| Reason (`state.reason`) | Kind | Means |
|---|---|---|
| `not_seen` | both | never seen, and no hint |
| `target_left_dimension` | both | in another dimension; the bodies are where the player was last seen, or cannot get there |
| `no_bodies` | both | no body is left in the job |
| the navigator's | goto | no way there |

## Snapshots
- `goto`: `stage` walking / arrived / ended, `detail` (a sentence part for chat), `reason`, `done`, `total`, `radius`,
  `goal`, `target?`, `seen?`, `online?`, `target_dimension?`, `gap?` (first body; left out until its first tick), `idle_ticks`, `stalled`,
  `bodies {id: {status: walking / arrived / failed, reason, gap?, end_pose}}`.
- `portal`: `stage` walking / building / breaking / crossing / done / ended, `detail`, `reason`, `portals [{dimension, pos}]`, `build?` (the build job's).
- `follow`: `stage` following / waiting / lost sight / ended, `detail`, `reason`, `target`, `distance`, `seen`, `online`,
  `last_seen?`, `last_seen_tick?`, `target_dimension?`, `gap?`, `last_walk_reason`, `idle_ticks`, `stalled`,
  `bodies {id: {status, gap?, reason}}`.

`stalled` is the stall rule as a report: a body on its way has not moved 0.75 blocks in 5 seconds. It ends nothing; a body
that waits near its player is not on its way.

## Queue, replace, stop
Not this unit: base `JobHub.replace`/`stop` and `JobQueue` serve every kind. Ops: `docs/BODY_ACTION_OPS.md`, "Job ops".

## attack job and guard layer
`AttackJob.factory(players, team, arenas, roster, facts, policy)`: kind `attack`, payload
`{target?: {mob: type} | {player: name} | {arena: name|true} | {}, weapon?: item}`. `policy` is a
`Function<String, DefensePolicy>` asked per body id, so each body fights to its own floor health and threat radius.

`GuardLayer.nights` turns on `Sleeper` (beds at night). `GuardLayer.chores` turns on `Handyman` (what base `job.Chores` finds due for a body with nothing to do). `Meals` feeds a body with no foe near unless its job says `Job.feeds`. `FollowJob.GUARD` is the follow job with a post it names as its `Ward`.

`GuardLayer` (one per host, ticked before the jobs) defends a body that is not in a fight of its own and lends it
back to its job after. Events (`events.emit(bodyId, type, data)`):
- `defense {action, reason, job}`: a step is begun (`job` is the job it borrowed the body from, or null).
- `defense_step {...defender outcome, job}`: a step ended.
- `defense_end {end: stopped|died|..., steps, job}`: the defence is over.

Ops (mod, job-safe): `defense_set {floor_health?, threat_radius?, ally_radius?, base_radius?, enabled?}` replies
`defense_set_done {defense: {defending, resting_ticks, policy, enabled}}` or `defense_set_failed {reason: bad_request,
detail}` (nothing changes); `defense_stop {}` ends a defence and lets the body rest. The body's `defense` is also in /state.

## What is remembered, and helpers
| Type | Use |
|---|---|
| `CompanionBook` | what the world remembers of each companion: its last safe cell and guard settings |
| `SafeSpot` | finds that safe cell: a dry stance the healthy body stood on, to come back to; writes are throttled |
| `SpawnSpot` | where a companion spawns or returns to; null means nowhere is known |
| `Defender` | carries out one `GuardAction`, polled once a tick |
