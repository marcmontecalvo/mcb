# Crew memory

Asked for on 2026-12-01: "anytime any of the bots pick anything up, put anything down, or open up
a chest, the memory of which bot and which chest has what items can be communal and updated across
all of them." Nothing is said in chat. Bots on different teams must not share.

Part 1 (the memory) comes first. Part 2 (errands) builds on it. Both are Java (mcb-core plus a thin
mcb-body host). Where a Python copy of this exists it is deleted, with no fallback.

## Terms

- **Crew**: bots that share. A crew is a name. Every body is in exactly one; the default is `all`.
  Putting a bot in a crew of its own turns sharing off for it. Teams are two crews.
- **Stock**: what one crew knows about one dimension: its containers with the contents last seen,
  when and by whom, and what is reserved out of them.

## Part 1: the memory

### mcb-core, unit `supply`, package `com.vulpine.mcb.core.crew`

`Crews` (one per server)
- `assign(bodyId, crew)`, `crewOf(bodyId)` (default `all`), `attach(Body, dimension)`,
  `detach(bodyId)`.
- `stock(crew, dimension)`: made on first use; the same object for everyone who asks.
- `members(crew, dimension)`: the attached bodies. What a body carries is always read live from
  `Body.inventory()`, never stored, so pickups and drops need no reporting.
- `save()` / `load(...)` as plain JSON-ready maps (no Minecraft types): containers only.
  Reservations and attached bodies are not saved. A loaded container is `known`, with
  `seenTick` 0, so it counts as old and is looked into again before anyone waits on it.

`CrewStock`
- Takes over the container map and the reservations from `SupplyLedger` (`addContainer`, `observe`,
  `forget`, `container(s)`, `available`, `reserve`, `renew`, `release`, `releaseAll`,
  `reservations`, pruning against the live block). `Container` gains `seenBy`.
- A double chest is ONE container, whichever half was opened: key it by one canonical half
  (the smaller cell), judged by the block state of the halves (see `BoxSlots`). Asking by the other
  half finds it.
- A reservation by a body of one job is seen by every job of the crew.

`SupplyLedger` keeps what belongs to the job: need, shortfall, share, stations, walk rules,
recipes. It is given a `CrewStock` (the constructor without one makes its own, for tests) and a
**scope**:
- `scope(Predicate<Cell>)`: the containers this job uses. Containers a job was told of
  (`supply_chests`, the delivery chest) or found near its site (`ChestView`) are always in scope. Scope only narrows what the job reads;
  what the job observes is always written to the stock.
- `doubt(cell)`: this job treats the container as unopened until it is seen again. It replaces
  `Supplies.lookAgain`'s `forget` + `addContainer`, which would wipe the crew's memory. Another
  bot's look inside ends the doubt.

A person counts too, but only beside a build that was told "the chests here": when a player closes a chest there
(`MenuCloseMixin`, `CrewStock.left`), the crew knows its contents as if a bot had looked. `CrewStock.welcome(job, place)`
says where; it ends with the job. Any other chest a person opens is theirs, and no crew hears of it.

Scopes:
- build: within 64 blocks of the template's box, not inside the template. A container of the crew's
  that comes into scope while the job runs is used from then on, and is protected from site
  clearing exactly like a `supply_chests` one.
- gather: within 64 blocks of the job's home. The job's own delivery container is never a source.

### Gather takes from chests first

Before it mines, kills or crafts, a gather worker takes from scoped containers what its plan needs
(the wanted item, then plan inputs and tools), with the existing `Fetch` (no crafting inside it).
Python did this with `GatherState.containers`; Java does not yet. What is taken is a plan input,
so the planner must be told it is available: re-plan from the inventory after the trip. A chest
found emptier than remembered re-plans; it never fails the job.

### mcb-body

- One `Crews` beside the `JobHub`. A body is attached when it is ready and detached when it goes.
  Dimension changes re-attach.
- **Every** container op counts, whoever asked for it: a job's, and a direct `container` bridge op.
  Success writes the contents (item totals) to the body's crew, `not_a_container` forgets it.
  A job's own `ledger.observe` stays; both write the same stock.
- Failed ops that moved part of the items (`container_full`, `inventory_full`) must leave the memory
  true: report the contents as they are after the op.
- The spawn request takes an optional `crew` (validated like other ids). Optional bridge op
  `crew_assign {body, crew}` changes it for a live body, refused while the body is in a job.
- A job belongs to the crew of its first body. Starting it with, or joining, a body of another crew
  is refused: `other_crew: <body> is in <crew>`.
- `GET /crews`: for each crew and dimension: containers (cell, contents, seen_by, seen_tick),
  members with what they carry, reservations. Published on the server thread like `/jobs`, once a second.
- Saved in the world's folder (`mcb-crews.json`, written to a temp file then moved) when the world
  saves and when the server stops; loaded when it starts. An unreadable file is moved aside and
  logged, never fatal.

### Python (companion)

- `crew` in a bot's `bot.json` is passed at spawn. Absent means `all`.
- `GatherState.containers`, `PlaceGraph.save_containers/load_containers` and their callers go.
  What still reads them (the defence weapon pickup) reads `GET /crews` instead.
- The companion's status/knowledge text tells the model what its crew's chests hold and what each
  crewmate carries, so "who has iron?" can be answered. Keep it short (totals, nearest chests first).

### Tests that must exist

Two jobs of one crew see one another's withdrawals at once; reservations across jobs; two crews see
nothing of each other; a bot moved to its own crew neither reads nor writes `all`; double chest both
halves; doubt does not touch the crew's memory and another bot's look ends it; save/load round trip,
two dimensions; broken file; scope (64 blocks, template, delivery chest); a chest learned mid-build is
used; simulator scenario: gather takes planks from a chest instead of chopping; simulator scenario:
bot A (job 1) opens a chest, bot B (job 2) goes straight to it with no peek; direct `container` op
updates the memory; partial moves; `other_crew`.

## Part 2: errands

A bot that needs a few items does not walk for them when a crewmate is already on the way to the
chest and comes back this way. It works across jobs.

- `Errands` in `CrewStock`: running supply trips (`Trip`: body, next container, where it returns to)
  and errands (`for`, `by`, items, state `TAKEN` / `CARRIED` / done, expiry). Ticks only.
- A trip is registered by `Fetch` when it sets out and ends with it.
- A worker about to start a fetch first asks: is there a trip of a crewmate, same dimension, whose
  container (not yet emptied by it) has what this body lacks, with free slots for it, returning to
  within 24 blocks of this body, and whose way (to the chest, then here) is shorter than this body's own
  round trip? The shortest such trip takes the errand. Only small asks: at most 4 stacks.
- The carrier's `Fetch` adds the errand to what it takes, reserved like its own. It is never
  shorted for it: own items first, then the errand's, as room allows.
- The asker counts the items as coming (`Supplies.underway`): it does other work meanwhile, and only
  waits when it has none. Waiting is bounded: the errand lapses when the carrier's trip ends without the
  items, the carrier leaves its job, dies or makes no progress for 5 s. Then the asker fetches by itself.
- Hand-over: the carrier, on its way back, walks to within 3 blocks of the asker and uses
  `Body.drop(items, toward)`. The asker stands still while the carrier is that close (at most 60 ticks),
  then picks up what still lies there (`DropWatch`). Nothing that was dropped is left behind: what the
  asker does not get within 100 ticks the carrier takes back and the errand ends.
- A handover may never block either job: every wait has an end, and the fallback is an own fetch.

Tests: the user's story (A on the roof needs five stairs; B, of another job, is walking to the chest
and comes back by: A never walks to the chest, B's trip grows by at most the detour); B's own load never
shrinks; asker dies, carrier dies, chest is empty, carrier's job is cancelled mid-errand; other crew is
never asked; no errand when its own trip is shorter.

## Not in scope

Reading a player's inventory or the chests a player opens (a person is not a crew member yet; the crew
map is keyed so that one can be added), chat about any of it, and a `/mcb` command for teams.
