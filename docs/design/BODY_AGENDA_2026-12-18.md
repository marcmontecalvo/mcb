# Body agenda: one owner per body, stops posted into its plan (2026-12-18)

Status: slices 1 and 4 are built. The guard, its meals, its nights and its chores are stops; build and gather give a
`Route`, and any other job is told through `Job.suspend`/`resume`, which only its route calls. `defend` is posted as
`DANGER`, one step above NOW, so that it also takes the body from a NOW stop (a night, a meal). Interfaces in `mcb-core/base/src/main/java/com/vulpine/mcb/core/job/` (`BodyAgenda`, `BodyAgendas`,
`Route`, `Pause`, `Urgency`, `StopRequest`, `StopWork`, `StopTicket`, `Rendezvous`).

## The model

Marc's GPS: a stop is added to the drive, the GPS takes the body there, the body does it, the GPS takes it back to
the route. Per body there is **one agenda**. The body's job worker is **the route**. Anything else (a teammate's job,
the guard, a chat order, the body's own needs) **posts a stop** into that agenda; it never touches the body.

Today four patterns do this four ways: the build `Worker` ladder (`restock`, `smelt`, `survey`, `stow`, `pickUp`,
`fell`, `fetch`, `meals` each with its own field and settle code), `GuardLayer` via `JobHub.suspend/resume`,
`Handoff` (172895a1: the receiver's worker drives the thrower's body, which its own job does not know, so the two
collide on `Body`'s one-action rule: "busy"), and `Consumables` inside each worker.

## Python first

At `1fcbf683` and at `9b37a088^` (`companion_host.py`) Python ran **one host per bot** with a **mailbox** serviced
inside the bot's own poll hook (`_service_mailbox`): outside callers queued work, the bot's thread ran it. The guard
raised `Defend` **only inside a guarded poll** (never in a halt or cleanup), halted the job's walk/dig, defended, then
"the job runs again: jobs re-plan from the world as it is". A stop of a fight set a rest (`DEFENSE_REST_S`). There was
no teammate hand-off and no general priority queue. Kept here: the per-body owner with a mailbox; preemption only at
declared points; replan, not resume; the guard's rest after an operator stop; defence events carrying the job id.
New here: urgency classes, deadlines, dedupe, and two-body work as two stops.

## Decisions

**D1. The agenda lives in the hub, keyed by body id** (`JobHub.agendas()` → `BodyAgendas`). Reason: requesters sit
outside the body's job (a teammate in another job, the guard, chat); the hub already owns membership and the claim
table. A body is attached when it joins the server, not when it joins a job, so a body in no job has an agenda whose
route is `Route.NONE` (always idle: stops start at once).

**D2. The route is the job's worker, bound per body.** Slice 1 adds `Job.route(bodyId)`; the hub binds it on join and
unbinds on leave. A `Route` does four things: says where it stands (`pause()`), gives the body up (`yieldBody`), lets go
of its claims when the stop is long (`letGo`), and decides afresh when the body is back (`rejoin`). `Job.suspend/resume`
are this contract under other names; they go in slice 4.

**D3. Break points are declared by the worker calling the agenda, inline** (`agenda.atBreak(Pause.BREAK, tick)` /
`IDLE`), at the exact place it would otherwise choose its next unit. True means a stop took the body; the worker
returns and does nothing for it until `rejoin`. Reason: a worker settles one unit and picks the next in the same
`step()`; a break read from outside a tick later would be missed. This is Python's poll hook. A job that does not call
`atBreak` (goto, follow, attack) gets a default: BREAK whenever its body runs no action, read at the hub's agenda tick.

**D4. Urgency classes.**

| Urgency | Starts | Examples |
|---|---|---|
| `NOW` | next hub tick; cancels the body's action, takes the body mid-unit | danger, starving, drowning |
| `AT_BREAK` | at the next `BREAK` or `IDLE` | eat, give/take a hand-off, a due pickup before despawn |
| `WHEN_IDLE` | only at `IDLE` | site drops, tidy-up |

A route may decline `NOW` from outside (`Route.guarded()` false: an arena attack fights for itself), as
`Job.guarded` does today.

**D5. Request shape** (`StopRequest`): `kind` (`eat`, `give`, `take`, `pickup`, `defend`...), `key` (dedupe), `from`
(who posted), `urgency`, `deadline` (tick, or none), `expectTicks` (short vs long), `work` (`StopWork`). `StopWork`
is `Task start(Body body, long tick)`: the agenda hands the work **its own body only**. A stop that needs another
body's progress reads it through a shared record (`Rendezvous`), never through that `Body`.

**D6. Outcome** (`StopTicket`): `PENDING → RUNNING → DONE | FAILED(reason)`, or `DECLINED(reason)`, `EXPIRED`
(deadline passed before it could start), `CANCELLED`. The requester polls its ticket (the tick model; no callbacks into
foreign code) and may `cancel()` or `escalate(urgency)`. Every change is a hub event (D10).

**D7. Ordering and dedupe.** One stop runs at a time per body. Pending stops order by urgency, then deadline (soonest
first), then post order. A post with the `(kind, key)` of a pending or running stop returns that ticket, raising its
urgency to the higher and its deadline to the sooner; nothing runs twice. After a stop ends, the next startable stop
runs before the route gets the body back (several stops in a row, as several stops on a drive). A `NOW` arriving
while a lower stop runs cancels it: that ticket ends `FAILED preempted:<kind>` and its requester decides whether to
post again. No automatic requeue: requeue hides why work was lost.

**D8. No code commands a body it does not own.** The hub hands jobs a guarded `Body` view: while the agenda holds the
body for a stop, every action the route starts fails at once with `body_on_stop` and a `body_conflict` event. A
collision becomes loud and named instead of a silent "busy". Stop work gets the plain body.

**D9. Back to the route = replan, not retrace.** `rejoin(ticket)` tells the worker the body is back; the worker
decides from where the body stands now (Python: "jobs re-plan from the world as it is"). Claims during the stop:
a **short** stop (`expectTicks ≤ SHORT_TICKS`, 600) keeps the route's claims (the cell it was building stays its);
a long one, or a short one that runs past `SHORT_TICKS`, gets `letGo(reason)` and gives back what only it held, as a
stalled worker does. During a stop the worker is **away**: its `StallWatch` does not run and restarts its window on
`rejoin`; `idleTicks` do not grow and `shareDone()` is false (it is coming back, as `supplies.away` does for restock
today); `WorkerStats` counts the ticks as `AWAY` with the stop kind as task.

**D10. Fail fast belongs to the requester; the agenda only reports.** The agenda never bans, caps or refuses repeat
posts. The requester ends after its 2nd identical failure with the reason (`Consumables` already does: `no_food`).
A requester that must end the route says so (`BodyAgenda.endRoute(reason, from)`: the body leaves its job with that
reason, as `stopReason` does now). Events, in the hub log under the body's job id (or none): `stop_requested`,
`stop_declined`, `stop_started`, `stop_preempted`, `stop_ended` (status, reason, ticks), each with `body`, `kind`,
`key`, `from`, `urgency`. A pending `AT_BREAK` stop with no break for `STARVED_TICKS` (1200) logs `stop_starved` once:
a worker that forgot a break point shows up in the log, not as a hang.

**D11. Two-body work is two stops sharing a `Rendezvous`.** A hand-off posts a `give` stop on the giver and a `take`
stop on the receiver. The rendezvous holds the items, the meeting point, the drop reservation (`Handoffs` from
172895a1 stays: reserved drops hidden from every other pickup), each side's `Leg`, the suck-back count and the end
reason. Each stop moves only its own body and writes only its own leg. Suck-back: the giver's stop sees items back,
counts it, both legs go to `REPOSITION` (receiver to where it landed, giver steps back), giver throws again when the
receiver's leg is `READY`; the 2nd suck-back ends the rendezvous `sucked_back`. If either stop ends (failed,
preempted, cancelled, expired) it ends the rendezvous with its reason and the other stop ends next tick with
`partner:<reason>`. Meeting point (`Rendezvous.Meet`): `AT_GIVER` (food: the hungry body is stopped anyway, the giver
finishes its cell and throws from where it is) or `AT_RECEIVER` (materials to a builder: the giver comes over).

## Stop or job step

Litmus: **serves the body or the team → stop; serves the job's own plan → job step.**

| Item | Today | Becomes | Why |
|---|---|---|---|
| `meals` (`Consumables`, eat / chest food / teammate food) | worker field, `midCell` gate | stop: `eat` AT_BREAK, NOW when starving; food trips AT_BREAK | serves the body; every job needs it, each re-implements it |
| teammate food (`TeammateFood`) | receiver drives both bodies | `take` + `give` stops | D11 |
| `pickUp` from `crew.fallen` due before despawn | ladder rung | stop AT_BREAK, deadline = despawn, posted by the job on its own body | competes with eat/hand-off for the same break; the deadline is the point |
| `pickUp` from `crew.siteDrops` | ladder rung | stop WHEN_IDLE, posted by the job | the canonical idle errand |
| `restock` (gather errand) | ladder rung | job step | the build's material plan |
| `smelt` | ladder rung | job step | the house's materials |
| `survey` (peek a chest) | ladder rung | job step | the job's supply knowledge |
| `stow` | ladder rung | job step | the job's supply accounting |
| `fell` | ladder rung | job step | the build's wood |
| `fetch` | ladder rung | job step | materials for a cell |
| gather `Eat` / hunting food (`feed`, `fetchFood`) | in `decide()` | `eat` stop; hunting stays a gather step the food stop asks the gather planner for | eating serves the body; the hunt uses the job's planner |
| gather floated/strayed drops | in `decide()` | job step | the job's own items |
| `GuardLayer` | `JobHub.suspend/resume`, drives the body itself | stop `defend` NOW, work = the `Defender`; operator stop = cancel + rest | danger is the textbook preemption |

## Slices (each merged green on its own)

1. **Agenda + hand-off as two stops.** Add the interfaces' implementations (`JobHub.agendas()`, hub tick runs agendas
   before jobs), the guarded body view (D8), `Job.route`, `Handoffs` + `DropView.withReserved` ported from 172895a1,
   `Rendezvous` + `GiveStop`/`TakeStop`. Build `Worker` and `GatherWorker` implement `Route` and call `atBreak` at
   their break points (build: where `midCell` is false today and where it goes idle; gather: before `decide`).
   `TeammateFood` posts the `give` stop on the mate; the receiver's side runs as the `take` work inside its own meals
   (its own body: the rule holds) until slice 2. **Deletes:** main's `TeammateFood.Ask` inline protocol; 172895a1's
   two-body `Handoff` driver is not merged (its reservation and its test scenarios are; the branch is closed).
2. **Meals.** A per-body needs watcher (hunger/health, port of `Consumables`) posts `eat` and food-trip stops;
   `take` becomes a real stop. **Deletes:** `meals` and the `midCell` switch in `Worker.step`, `meals.active()` in
   `busy()`, `meals.cancel()` in `stop()`, gather's `Eat`/`hunger.due` branch in `decide()`, `Consumables` as a worker
   member (its fail-fast moves into the watcher, which calls `endRoute("no_food")`).
3. **Pickups.** `crew.fallen` due pickups and site drops become stops the build posts on its own bodies.
   **Deletes:** the `pickUp` field, its settle block and `startPickUp` in `Worker.step`, the `decideOrPickUp` detour.
4. **Guard (built December 29, 2026).** `GuardLayer` posts `defend` NOW stops. **Deletes:** `JobHub.suspend/resume/suspended`, the hub's
   `suspended` map, `Job.suspend/resume` (replaced by `Route.yieldBody/letGo/rejoin`), `Job.guarded` (→
   `Route.guarded`).

## Test plan

- **Slice 1, unit (`BodyAgendaTest`):** ordering (urgency, deadline, post order); dedupe raises urgency and pulls the
  deadline; AT_BREAK waits for `atBreak`, WHEN_IDLE ignores BREAK; NOW cancels the body's action and preempts a lower
  stop (`preempted:<kind>`); chained stops run before `rejoin`; short stop keeps claims, overrun calls `letGo` once;
  deadline → EXPIRED; unguarded route declines NOW; body in no job runs a stop at once; `stop_*` events with fields;
  `stop_starved` once; guarded body view fails a route action with `body_on_stop`.
- **Slice 1, rendezvous (`RendezvousTest`, `GiveTakeStopTest`, `HandoffSimTest` ported):** happy path both meets;
  giver mid-cell finishes it first; suck-back once → reposition → DONE; twice → `sucked_back`; receiver preempted →
  giver ends `partner:preempted:defend`; reserved drop invisible to build `Fallen`, gather, strays; no `busy` collision
  in any scenario (assert no `body_conflict` event).
- **Slice 1, workers:** build and gather sims with a teammate-food hand-off mid-build: the giver's cell completes,
  the giver rejoins and decides afresh; stall watch does not fire during the stop; `shareDone` false while away.
  Live: one 3-bot build with an empty-bag builder (no food) and a fed teammate; walkthrough shows `stop_started give`
  after a cell, not mid-cell.
- **Slice 2:** eat AT_BREAK vs NOW-when-starving; two misses → `no_food` ends the route with reason; gather no longer
  eats inside `decide`. Port the `ConsumablesTest` cases to the watcher.
- **Slice 3:** due pickup beats WHEN_IDLE site drops at a break; despawn deadline → EXPIRED event; existing deferred
  pickup tests pass unchanged in meaning.
- **Slice 4:** port `GuardLayer` tests: defend preempts mid-walk, job rejoins and replans; arena attack declines;
  operator stop → rest; body death ends the stop `died` and the job is not rejoined.

## Pushback

- **Break points are a new duty for every worker.** A missed `atBreak` call starves AT_BREAK stops. `stop_starved`
  makes it loud; it does not fix it.
- **Two stops cost more than one driver.** Two state machines, a shared record and a tick of lag reading the other
  side, versus 172895a1's single `Handoff`. It is the price of no collisions; the protocol itself (approach, throw,
  watch, suck-back) is reused, only split by side.
- **The litmus blurs at pickups.** Fallen scaffolding is the build's material, yet it competes for the same break as
  eating and has a deadline. Making it a stop the job posts on its own body buys one arbiter for deadlines; leaving it
  a job step is defensible. Slice 3 is the cheapest to drop.
- **Preempt-and-replan loses in-flight work** (a half walk, a held cell on a long stop). Python accepted this; so do we.
- **The guarded body view** costs one delegating class over `Body` (about 25 methods) and breaks code that compares
  body identity; slice 1 must check for that.
- **Hub tick order becomes load-bearing:** agendas tick before jobs, so a NOW stop wins the tick it was posted for.

## Review amendments (2026-12-18, applied before slice 1)

- **A1. A plain walk is a break.** GPS reroutes while you drive. A build or gather worker walking to a stand, chest or
  tree calls `atBreak(BREAK)` on each tick of the walk; if a stop takes the body, the walk is dropped as *abandoned*
  (not a failure, no deferral, claims kept per D9) and the worker replans on `rejoin`. **Not** a break: placing or
  breaking, a pillar-up or scaffold climb, bridging out, any walk whose next step is a foothold the worker is laying
  (`Worker.laying`), standing on a scaffold column. Test: a hand-off posted while the giver is on a 20-block walk
  starts within a few ticks, not at the walk's end.
- **A2. Preemption is not a failure.** `preempted:<kind>` and `partner:preempted:<kind>` never count toward a
  requester's "2nd identical failure" (`Consumables` miss counting included): the requester was interrupted, not
  refused.
- **A3. Meeting point per request, by what a player would do** (answers open question 1): the giver always finishes
  its current unit first; food → `AT_GIVER` (the hungry one walks over); materials to a working builder →
  `AT_RECEIVER` (the giver comes over); if one side is idle or waiting, that side walks.
- **A4. `SHORT_TICKS = 600`** is a named constant (`BodyAgenda.SHORT_TICKS`), reported in `stop_ended` (answers open
  question 2).
- **A5. Guarded body view audit.** Slice 1 greps every `mcb-core` unit for `Body` identity (`==`, `equals`, identity
  maps keyed by `Body`) and makes each one id-based where the view would break it; the commit lists what changed.
- Open questions 3 and 4 stay as written (3 is settled by A2; 4 is a slice 3 decision).

## Open questions for Marc

1. Hand-off meeting point: per request (`AT_GIVER` for food, `AT_RECEIVER` for materials), or always the giver goes over?
2. Short stop threshold: keep the route's claims for stops up to 600 ticks (30 s)?
3. A stop preempted by danger fails to its requester (who may post it again) rather than being requeued: agreed?
4. Fallen-scaffolding pickups as stops (slice 3) or left as a build step?
