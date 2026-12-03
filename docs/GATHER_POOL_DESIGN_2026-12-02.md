# Gather pool and shared deposits — design (2026-12-02)

Status: design, not implemented. Owner decisions of December 2 are binding (memory "Gather: pooled work, shared
deposits"); this doc turns them into code changes. Source paths below are under
`mcb-core/gather/src/main/java/com/vulpine/mcb/core/gather/` and test paths under
`mcb-core/gather/src/test/java/com/vulpine/mcb/core/gather/` unless written out in full.

## 1. The fault

`GatherJob.allocate` (`GatherJob.java:305`) gives each body a fixed share from `WantSplitter.divide`
(`WantSplitter.java:30`). A body that finishes is given part of another body's remainder by `takeOver`
(`GatherJob.java:244`) when `helps` says the remainder is worth splitting (`GatherJob.java:258`, `MIN_MORE = 4`,
`WantSplitter.java:21`). The given part is a number, not a place: the done body cannot work the vein the busy one
stands in, because the "mine apart" rules keep it off (patch zone `Candidates.PATCH = 6`, `Candidates.java:13`;
`ELBOW = 7`, `Candidates.java:15`; `MineTargets.roomy`, `MineTargets.java:107`; underground `seenNear`,
`Candidates.java:26`). So it explores for a new vein. In G3 ore with 2 bodies (commit 0fbd549e, handoff P30) the done
body was given 6 of the last 12 iron, explored ~1100 ticks, and the busy body finished its own 6 and idled ~1244
ticks: 3355 → 4438 ticks.

The root cause is that work is divided by count before anyone knows where it is. The fix is to divide places, not
counts: one pool of work per want, found sources recorded as shared deposits, and bodies pulling the next piece.

## 2. Terms

- **Deposit**: a found source with its exact blocks, shared by the job. Two kinds:
  - **Vein**: a 26-connected group of ore blocks that drop the same item (`iron_ore` and `deepslate_iron_ore` are one
    vein). Split between bodies by side.
  - **Tree**: the logs of one fellable tree, as `FellTree.of` (`FellTree.java:60`) bounds it. Never split; one body
    fells it.
- **Bulk**: dig-anywhere blocks (stone, the stone variants, deepslate, dirt, grass, sand, red sand, gravel, moss, clay
  and sugar cane; owner, December 2). No deposits; bodies fan out and stop at the count.
- **Animals**: bulk-like. Herds move and every kill is one atomic piece under its existing `mob:<uuid>` claim
  (`HuntAnimals.java:190`).
- **Piece**: what the pool hands one body: a side of a deposit, a bulk share, a search, or help for another body.
- **Seat**: a body's place on a deposit, with an **anchor** cell (where it digs). A body's **side** is the set of
  deposit cells nearer its anchor than any other seated body's anchor.
- **Started**: a body has broken at least one block of the deposit it sits on.

## 3. The deposit model

### 3.1 Which blocks make deposits

The source data has no vein/bulk distinction today (`SourceFacts(where, requiresTool)`; ores are
`"where": "underground"` like stone, `knowledge/sources/vanilla-26.3.json:123`). Add `"deposit": "vein"` to every ore
entry (coal, copper, iron, gold, redstone, lapis, diamond, emerald and their deepslate forms) and read it as
`SourceFacts.deposit()` → `VEIN | TREE | BULK`. Logs say `"deposit": "tree"`; it is never read from `where`, since a
vine is `where: tree` and is no tree to fell. Everything without the field is `BULK`. This lives in data, not in a Java
list, so a new ore is one JSON line. (Done in step 1, `234d2eec`.) Nether gold, nether quartz and ancient debris have
no source entries yet: the source data has no dimension, and listing them as `underground` would send bodies looking
for quartz in the overworld. They get entries with the dimension when nether gathering is built.
`GatherSources.Block` (`GatherSources.java`) gains the `deposit` kind next to `kind` and `search`.

### 3.2 What a deposit stores

New class `Deposit`:

- `id` (stable within the job: kind + item + the lowest cell, so two bodies noting the same vein get the same id),
- `kind` (`VEIN`/`TREE`), `item` (the drop, e.g. `minecraft:raw_iron`), `blocks` (the block kinds that drop it),
- `cells` — the standing ore cells, `broken` — how many were broken by the job,
- `perBlock` — expected yield per block (`GatherSources.Block.yield`; redstone and lapis drop several),
- `open` — the flood fill touched an unloaded cell, so the deposit may be larger than recorded,
- `seats` — body id → anchor cell, and `started` per seat.

Derived, never stored: `workable` cells (live state still matches; `Candidates.sealed` — no water, lava or waterlogged
neighbour, `Candidates.java:35`; not in `request.protectedCells`/`kept`), `remaining()` = workable cells ×
`perBlock`, and `finished()` = no workable cell left. Cells that are not workable do not count toward remaining and do
not hold a deposit open, so a vein behind lava is finished as far as the pool is concerned.

### 3.3 Detection and bounding

New job-level class `DepositBook` (one per `GatherJob`, beside `Searched` and `Strays`).

- `MineTargets.scan` (`MineTargets.java:214`) already reads one `WorldScan.Query` per walk through `JobContext.scan()`
  and returns `Found(cell, block)`. Each found cell whose block is a `VEIN` source and is not already in a deposit is
  passed to `book.note(found)`.
- `note` flood-fills from that cell over `world().state(cell)`, 26-connected, taking cells whose block drops the same
  item. A `null` state (unloaded) marks the deposit `open` and stops there. No size cap: the fill is bounded by the
  loaded world and by the deposit itself.
- A later `note` of a cell adjacent to an open deposit re-fills from it and merges; two deposits that turn out to touch
  merge into the older id (seats and counts carried over).
- Trees: a found log is passed to `FellTree.of(job, log)`. A tree it returns becomes a `TREE` deposit with exactly
  those logs and one seat. Logs it refuses (huge trees, logs without grown leaves; `FellTree.java:60`) are flood-filled
  as a log `VEIN` deposit, split by side like ore. That covers 2×2 jungle trees and the two log columns of
  `ClaimedWorkTest.twoBodiesShareOneTree`.
- A `local` job (refill on its site, `Candidates.near(home)`, `Candidates.java:22`) only notes cells within its
  radius, as today's `valid` (`MineTargets.java:180`) does.

### 3.4 Updates

Lazy, not watched. Each time the pool weighs deposits or `MineTargets` picks targets from one, the deposit's cells are
re-read with `world().state` and cells that no longer match are dropped (counted as `broken` if a job body broke them,
which `MineBlocks.startBreak` reports). A deposit is a few dozen cells and is read only when a body asks for work or
targets, so this is cheaper than a `JobContext.watch` box per deposit and has no missed-event case. A cell a player
breaks just disappears; a cell that comes back is picked up by the next `note`.

### 3.5 Coverage

`book.covered(want)` = Σ `remaining()` over unfinished deposits whose item fills the want (`Wants` group rules apply:
any log fills `#logs`). Cells that any body has in `Rejected` (`Rejected.java`, 600 ticks / 4 blocks) are left out of
coverage, so a vein nobody can reach does not stop the search; they stay in the deposit and anyone may still try them.

## 4. The pool

### 4.1 What replaces what

New job-level class `WorkPool`, owned by `GatherJob`. It replaces, for raw wants, `WantSplitter.divide`,
`GatherJob.divide/share/smallest/takeOver/helps/assignHelp` and the `settled` re-offer loop. There are no per-body
quotas for raw wants any more; the team count is the only count.

A want is **raw** when the planner's step that produces it for one unit is `Gather`, `Hunt` or `Shear`. Anything else
(`Craft`, `Smelt`, `Transform`) is **crafted** and goes through `CraftSplit` (section 6).

### 4.2 Pieces and pulling

```
record Piece(String want, Kind kind, Deposit deposit, int count, int base)
enum Kind { DEPOSIT, BULK, FIND, HELP }
```

`GatherWorker.decide` (`GatherWorker.java:155`) today settles when its share is empty. Instead it calls
`job.pool.next(worker, tick)` and either gets a piece or nothing. The worker plans `{want: base + count}` with
`base` = what this body already holds and has delivered of the want, so the plan, its tools and its tool wear are sized
to the piece (`GatherPlanner.plan`; `MineBlocks.targetCount = held() + itemCount`, `MineBlocks.java:59`).

- `DEPOSIT`: `count` = the expected yield of the body's side. `MineBlocks` for a deposit piece does not end on
  `targetCount`; it ends when the side is empty (`advance`, `MineBlocks.java:73`, gains that end case). The count only
  sizes the tools.
- `BULK`: `count` = ceil(team shortage / bodies on bulk pieces of that want). A sizing hint; the team count stops
  everyone (4.5).
- `FIND`: the existing gather step with no deposit: `MineTargets` scans with the fan-out rules, and when the target it
  picks is a cell of an unworked deposit the body is seated there and the piece becomes `DEPOSIT`. With nothing in
  view it explores through `Search` as today (`GatherWorker.explore`, `GatherWorker.java:300`). `count` =
  uncovered (4.3), for tool sizing.
- `HELP`: the HelpDesk quota of today's `assignHelp` (`GatherJob.java:318`), handed out last (section 7).

### 4.3 What a free body takes

For each raw want still short, in want order, for which the body is able (its plan for one unit has no `missing` and
the want is not lost for it; today's `able`, `GatherJob.java:297`):

1. **An unworked known deposit** (no seats) — the cheapest by path-free distance ÷ remaining yield, with the fan-out
   rules applied to its nearest cell (not within `ELBOW` of another body's anchor or whereabouts, its patch not busy).
   The body is seated with its anchor at the deposit's nearest workable cell. Trees are chosen here; the tree elbow
   (handoff P14b, `TreeUnitTargetsTest`) is this rule.
2. **Search**, when uncovered = team shortage − `book.covered(want)` > 0: a `FIND` piece.
3. **Join a worked vein** — the one with the most remaining yield per seated body. Trees are never joined.
4. **Wait** `candidate_claimed` (declared), when every workable cell of every known deposit is claimed or seated and
   uncovered ≤ 0: what is in hand covers the want.

A body that holds a `FIND` piece wraps up its walk (`Explore.wrapUp`) when a deposit found by anyone makes uncovered
≤ 0, and pulls again.

### 4.4 Splitting a vein by side

- Each seat has an anchor: the cell the body is breaking, else its next target, else the last cell it broke, else its
  entry cell.
- A body's side is the workable cells of the deposit whose nearest anchor is its own (Euclidean, ties to the lower body
  id), minus cells this body has in `Rejected` (they go to the next nearest anchor) and minus cells another body holds
  a claim on.
- A joining body's entry cell is the unclaimed workable cell `c` that minimises `dist(body, c) − dist(c, nearest
  other anchor)`: near the joiner and far from those already digging, so it comes in from the opposite end.
- Per-block claims: when a walk starts, the body takes `cell` claims (`ClaimKey.cell`, through `StepBoard.take`) on all
  of the walk's candidates (up to `MineTargets.CANDIDATES = 8`), not only on the block being broken
  (`MineBlocks.startBreak`, `MineBlocks.java:217`). On arrival it keeps the claims of the cells it will break from
  there and releases the rest. A re-split therefore never moves a cell a body is walking to or breaking. A block is
  never broken twice.
- When a body's side is empty, sides are recomputed with current anchors. If that gives it cells, it goes on (this
  holds after the total is met too). If not, its deposit piece is done and it pulls from the pool.
- Patch, `ELBOW`, `roomy` and `seenNear` do not apply to cells of the body's own seated deposit. They still apply to
  bulk targets, to choosing an unworked deposit, to `FIND` scanning and to explore points, so idle bodies still fan
  out. `valid`'s remaining checks (`kept`, live state, `sealed`, `floored`, `local`) apply everywhere.

### 4.5 Stop rule

The job counts each want as today (`GatherJob.lacking`, `GatherJob.java:367`: delivered in deliver mode, carried
otherwise). When a want's shortage reaches zero, the pool hands out no new piece for it, and:

- **`finish_deposits` on (default)**: a body on a `DEPOSIT` piece it has *started* keeps its side and re-splits within
  that deposit until it is finished, then pulls (and gets nothing for that want). A body seated but not started
  (still walking to its first cell) is unseated and wraps up. `BULK`, `FIND`, `HELP` and animal pieces of that want
  wrap up at once (`GatherWorker.reassign`, `GatherWorker.java:97`, keeps its existing "a walk that still serves goes
  on" semantics).
- **`finish_deposits` off**: every piece of that want wraps up at the count. A tree already started still comes down
  whole (`FellTree` contract, `TeamTest.aTreeBeingFelledComesDownWhole`; section 11.2).
- Bulk and animals stop at the count either way. "At the count" means a break or a kill in progress completes, so one
  or two over is possible, as today.

The job ends as today when every worker is settled. With finishing on that is after the last started deposit is
mined out and, in deliver mode, delivered. Overshoot is expected: G3 logs 300 ends at 300 plus at most one tree per
body.

### 4.6 Re-offering

Settled bodies are offered work again on pool news: a deposit noted or merged, a body leaving or dying (its seats and
claims released, `StepBoard.releaseAll`), a piece released, a want un-met by a death. This replaces the
`settled`/`shareDone` loop in `GatherJob.tick` (`GatherJob.java:189`).

## 5. The request option

`finish_deposits`, boolean, default `true`.

- It names the behaviour it switches, positively, so the default reads as "yes" and there is no double negative.
- It matches the request's other boolean, `starter_tools` (default `true`), parsed the same way in `GatherRequest`.
- `rush` says what the caller hopes for, not what the job does. "Rush" with finishing off is not faster in total time,
  only shorter after the count, so the name would mislead.

### 5.1 Ore on the way: `grab_ores`

Owner, December 2: a body that comes across ore it is not looking for mines it, as a person would (looking for coal and
seeing iron, take the iron; copper on the way, take the copper). Boolean `grab_ores`, default `true`; speed and scaling
tests that measure only the wanted work turn it off.

- **What counts.** Any `VEIN` source (3.1) the body can mine with a tool it holds (the drop table's tool tier), that is
  not already a want of the job (wants go through the pool as usual). Not logs, not bulk, not animals.
- **Coming across it.** A vein cell the body's own scans return (the `MineTargets` scan for its current work, `Explore`
  looks) within `GRAB_REACH` of where the body is or is going: 8 blocks horizontally, 4 vertically, measured from the
  body and from the stands of its current walk. That is ore it walks past or digs beside, not ore it would travel for.
  The constant is a reach, not a failure limit; its value is measured in step 7b.
- **When.** At a clean point (after the current break or at the end of the current walk, the same points `wrapUp`
  uses), the body takes the grab as a short piece of its own, then resumes what it was doing. The vein is noted in the
  `DepositBook`, so the grab is a seat on a deposit and the vein is mined out (finishing applies; with
  `finish_deposits` off the body still takes the whole vein, since one ore of it was never the count). Another body of
  the job does not join a grabbed vein unless its item is a want.
- **Tools.** The grab uses `ToolPolicy`'s lowest adequate held tool. It is skipped when that tool's remaining uses are
  needed for the body's own piece (the plan's tool budget), so a body after diamonds does not wear its iron pickaxe on
  coal it has a stone pickaxe for, and does not grab at all with the only pickaxe its diamonds need.
- **Full pack.** Before skipping ore for room, the body throws away junk it dug through: bulk blocks (cobble, dirt,
  gravel, the stone variants, sand) that are not a want of the job and are not part of its kit, as
  `aFullBodyInTheOpenThrowsAwayWhatItDigsThrough` already does for what it digs. Only a pack full of wants, kit and ore
  skips the grab. Ore is never thrown away for junk.
- **Accounting.** Grabbed items are not wants and do not count toward the job; they are kept, and delivered to the
  chest in deliver mode with the rest. Event `ore_grabbed {body, deposit, item, count}`.

`API.md` payload gains both options; the "Who is done takes over" and "Less than 32 of a want is not split" lines
(`mcb-core/gather/API.md:84`) and the share wording at `API.md:50` and `API.md:82` are rewritten to the pool.

## 6. Crafted wants: `CraftSplit`

Replaces `WantSplitter` (and its `MIN_SHARE = 32`, `WantSplitter.java:16`).

- Eligible bodies: the plan for one unit from the body's inventory has no `missing`, and the want is not lost for it.
- Each body's committed part is what it owns of the want (`GatherJob.owned`, `GatherJob.java:334`: inventory plus its
  furnace batches).
- The rest is split in whole crafts (`Craft.resultCount`; one smelt is one unit) among
  `min(eligible, crafts left)` bodies, cheapest plan first (planner cost of one unit, as `headStart` today), larger
  parts first. 5 furnaces, 2 bodies → 3 and 2. 64 sticks = 16 crafts → 8 crafts each. A single item is never split.
- A body's own tools and the intermediates feeding its own crafts stay in its own plan. Their `Gather` steps use the
  `DepositBook` for targets and seats (so a body mining iron for its pickaxe shares a vein by side), and follow the same
  finishing rule as raw wants (owner, December 2): a started vein is mined out unless `finish_deposits` is off. What it
  gives beyond the step count is kept (and delivered in deliver mode), not smelted or crafted.
- When a body is free, uncommitted whole items are re-split, never below what a body owns plus the item it is making.

## 7. Existing machinery

| Thing | Fate |
|---|---|
| `WantSplitter`, `WantSplitterTest` | Deleted. `CraftSplit` + `CraftSplitTest` for crafted wants; `WorkPool` for raw. |
| `GatherJob.takeOver`, `helps`, `share`, `smallest`, `divide`, `turn`, `MIN_MORE` | Deleted. |
| `GatherJob.allocate`, `assignHelp`, `settled` loop | Replaced by `WorkPool` (raw) and `CraftSplit` (crafted), called on join/leave. |
| `GatherJob.able`, `owned`, `collected`, `delivered`, `carried`, `lacking` | Kept. |
| `share_done` / `declareShareDone` (`GatherJob.java:42`, `:235`) | Kept, name unchanged (`scripts/analysis/idle_gaps.py:114` and old runs read it). New trigger: `pool.next` returns nothing for a body while another still holds a piece. Once per idle stretch, re-armed when a piece is given. |
| `Search`, `Searched` | Kept, used by `FIND` pieces. A want's `Search` survives from piece to piece; `GatherWorker.assign` (`GatherWorker.java:123`) resets it only on job join/leave. |
| `StepChooser` | Kept. `start` (`StepChooser.java:125`) passes the piece into `MineBlocks`. `helped` and `help_coming` (`:99`, `:146`) kept. |
| `HelpDesk`, `Deliveries.fetchHelp` | Kept. Help becomes the pool's `HELP` piece, offered last before nothing, for intermediates of crafted shares, while there is a chest. |
| `Deliveries.deliver` `due` (`Deliveries.java:57`) | Changed: everything held of the job's wants is due, so overshoot lands in the chest. Kit reserves (`carry_logs`) still only apply to items the job does not want. |
| `Strays` | Unchanged: job-level, followed on by whoever works near. |
| `MineTargets.next/roomy/best/valid` | Changed: deposit pieces draw from their side with no patch/elbow/roomy/seenNear; `FIND`/`BULK` keep today's pipeline minus cells of seated deposits. |
| `Candidates` constants | Kept, for fan-out only. |
| `FellTree` | Kept; its claim (`FellTree.java:68`) is the tree deposit's one seat. |
| `Rejected` | Kept, per body; feeds side and coverage. |

Events added (`API.md`; every job event type starts `job_`): `job_deposit_found {deposit, kind, item, cells, open}`
(`cells` is how many), `job_deposit_seat {body, deposit, entry}`, `job_deposit_done {deposit}`,
`job_piece {body, want, kind, count, deposit}`. These make the "who joined what" question a log query instead of a
guess.

## 8. Tests

### 8.1 New tests, written first

Built on the same rig as `TeamTest` / `GatherScenariosTest`.

1. `twoBodiesSplitOneVeinFromOppositeSidesAndBothMineUntilDone` — one 12-block iron vein in a line, two bodies, want 12.
   Body B starts far from A. Assert: B's first broken cell is at the end away from A; neither breaks a cell twice;
   both break ≥ 4; neither idles while the vein has unclaimed cells; the job ends `done` with 12.
2. `aVeinHoldingMoreThanTheWantIsMinedOut` — one 12-block vein, want 5, `finish_deposits` default. Assert 12 mined,
   job `done`, report shows 12.
3. `withFinishingOffMiningStopsAtTheCount` — same world, `finish_deposits: false`. Assert 5 (or 6 with a break in
   flight), vein left standing.
4. `bulkCobbleStopsAtTheCount` — two bodies, COBBLE 40, finishing on. Assert 40–41, no body keeps digging.
5. `aFreeBodyExploresOnlyWhenKnownDepositsDoNotCover` — two cases. (a) Two known veins of 12, want 20, two bodies:
   no `FIND` piece, no explore walk. (b) One vein of 12, want 30: the second body gets `FIND` and explores.
6. `fiveFurnacesSplitThreeAndTwo` — `CraftSplitTest`, two eligible bodies → 3 and 2; also 64 sticks → 32/32 by crafts;
   a body that cannot reach the inputs gets none.
7. `oreOnTheWayIsGrabbed` — want coal; an iron vein and a copper vein lie within reach of the coal and its route, a
   third iron vein 20 blocks off. Assert both near veins mined out, the far one standing, the coal want met. With
   `grab_ores: false`, neither is touched.
8. `aFullPackThrowsCobbleNotOre` — a body full of cobble and wants meets iron on the way: it throws cobble and takes
   the iron. A pack of wants and kit only: the grab is skipped.
9. `aGrabDoesNotWearTheToolTheWantNeeds` — want diamonds with one iron pickaxe and a stone pickaxe; coal on the way is
   mined with the stone pickaxe. With the iron pickaxe alone and its uses all needed, the coal is left.

Unit tests for `DepositBook`: flood fill joins deepslate and stone forms; 26-connectivity; open on unloaded and merge on
re-note; lazy drop of broken cells; coverage excludes rejected and unsealed cells; sides and joiner entry; trees
as one seat, leafless log columns as a vein.

### 8.2 Existing tests that change

- `WantSplitterTest` — deleted with the class; its crafted cases move to `CraftSplitTest`.
- `TeamTest.twoBodiesSplitAndFinish` — sand is bulk: assert the sum (64) and that both dug, not 32/32.
- `TeamTest.whoIsDoneTakesOverWorkOfTheOther`, `whoIsDoneTakesATreesWorthFromTheOther` — become "a free body joins the
  vein" and "a free body takes an unworked tree"; no counts handed over.
- `TeamTest.whoHasNothingLeftToTakeOverSaysSoOnce`, `whoIsGivenWorkAndDoneAgainSaysSoAgain` — same names of event,
  new trigger (4.5 / table above).
- `TeamTest.aTreeBeingFelledComesDownWhole` — kept; now also asserted with finishing off.
- `ClaimedWorkTest.twoBodiesShareOneTree` — the two leafless log columns are a log vein split by side; should pass.
- `ClaimedWorkTest.exploresWhileAnotherFellsTheOnlyTree` — split: if the tree covers the want, the other body waits
  (`candidate_claimed`, then `share_done`); if not, it explores.
- `TreeUnitTargetsTest` — its elbow cases move to "choosing an unworked deposit".
- `GatherScenariosTest`:
  - `grove` (G3 logs): logs ≥ 300 and ≤ 300 + bodies × the largest tree; each tree felled by one body (kept).
  - `veins` (G3 ore): RAW_IRON ≥ 96, every started vein mined out, 2 bodies at least 1.7× faster than 1, and a
    `job_deposit_seat` of a second body on an already seated vein.
  - `quarry` (G3 stone): unchanged, stops at 360.
  - `g5`: 6 furnaces / 3 bodies now splits 2/2/2, so `help_coming` is no longer expected; the help assertion moves to a
    new `g5HelpForOneFurnace` (1 furnace, 3 bodies, chest).
  - `g6ARefill*`: unchanged (bulk, local).
  - `g9`/`g10` animals: unchanged expectations.
- `ReassignWalkTest` — "share" in names becomes "piece"; the semantics of walks that still serve are unchanged.
- `tests/test_idle_gaps.py` — unchanged (event name kept).

## 9. Implementation order

Each step is one issue, merges green on its own, tests first, sized for one Sonnet agent. No step leaves two paths for
the same want.

1. **Deposit kinds in data.** `"deposit": "vein"` on ores, `SourceFacts.deposit()`, `GatherSources.Block.deposit`.
2. **`Deposit` and `DepositBook`.** Flood fill, open/merge, lazy refresh, trees via `FellTree.of`, coverage, sides,
   joiner entry. Unit tests only.
3. **Book in the targets.** `MineTargets.scan` notes deposits; `FIND` candidates skip seated deposits; picking a vein
   cell seats the body; walk candidates are claimed at walk start, released on arrival;
   `job_deposit_found`/`job_deposit_seat`.
4. **Sides** (done December 2; notes below). Deposit pieces draw from their side without patch/elbow/roomy/seenNear;
   `MineBlocks` ends on side empty; re-split within a deposit; tree elbow moves to unworked-deposit choice
   (`TreeUnitTargetsTest`).
5. **`WorkPool` for raw wants, stopping at the count.** Pieces, pull in `decide`, choice order, explore only when
   uncovered, bulk sizing, animals, `Search` kept across pieces, delivery of all held wants; delete
   `takeOver`/`helps`/`share`/`smallest`/`MIN_MORE`; new `share_done` trigger. New tests 1, 4, 5; `TeamTest`,
   `ClaimedWorkTest`, G3 updates.
6. **Finishing.** `finish_deposits` (default true) in `GatherRequest` and `API.md`; started/unstarted rule; new tests 2
   and 3; G3 ore/logs assertions with overshoot.
7. **`CraftSplit`.** Whole-craft split, no `MIN_SHARE`, re-split when free; delete `WantSplitter`/`WantSplitterTest`;
   new test 6; G5 to 2/2/2.
8. **Help as a pool piece.** `assignHelp` moves into `WorkPool` as `HELP`; `g5HelpForOneFurnace`.
8b. **Ore on the way.** `grab_ores` (5.1): grab as a short piece at a clean point, lowest adequate tool within the
   tool budget, junk thrown before ore is skipped, `ore_grabbed`; new tests 7 to 9; G3 speed tests set
   `grab_ores: false`.
9. **Measure and record.** Simulator G3 ore/logs/stone at 1/2/3 bodies against the 3355-tick baseline (2 bodies), then
   one live companion gather under the lab rules; measure `GRAB_REACH` on a mixed-ore scenario; update
   `docs/ROADMAP.md`, `docs/IMPLEMENTED.md`, `docs/DECISIONS.md`, `docs/DECISION_MATRIX.md`, handoff P14 (now intended),
   P14b (folded into step 4), P30 (closed by step 5).

### 9.1 As built in step 4

- **Seat lifetime.** A seat lasts while its body mines or eats (`WorkTask.keepsSeat`), also across a new mining task
  (a re-divided share, a new plan, a gather step for something else that takes no seat). It ends when the body starts
  other work (smelt, craft, deliver, chest, search, hunt: a body away holds no side), its side is empty, it sits down
  elsewhere, settles or leaves. Ending it with every task made two bodies lose their veins to a re-divided share and
  walk past each other to swap them (G3 ore, 3 bodies: 3541 ticks, against 3007).
- **Anchor and entry (4.4).** The first seat of a body is at `Deposit.entry` too (nearest, when alone). Until it has
  broken a block the anchor stays at the entry, and with others on the deposit its walk is ranked from there; after
  that the anchor follows the next target. Moving the anchor to the next target before the first break let a joiner's
  anchor drift to the face nearest it and cut the sides along instead of across.
- **Seated before claiming.** Sitting down on a vein with others in the job costs one declared tick (`taking_side`),
  so that bodies choosing in the same tick see each other's seats before anyone claims. Claims never move: a body that
  joins after a walk has set out gets what that walk did not claim.
- **A walk is for one side of one deposit.** Up to step 3 its 8 candidates could span veins.
- **Side empty.** Started: the body gets up and `MineBlocks` ends done. Not started: it gets up and chooses again in
  the same step.
- **For step 5.** `Answer.SPENT` is the end of a `DEPOSIT` piece, `join` is 4.3 item 3. Not built: 4.3 item 1 over the
  whole book (a body only takes deposits its own scan shows, so it may join a vein in view while an unworked one is
  known further off), distance in the join ranking, and the stop rule. `takeOver` re-divides counts at the end of a
  job and sends a body far for a block or two; it is a large part of the spread between runs of the ore scenarios
  (switched off, two bodies over 16 vein layouts took 8% less time). It goes with step 5.
- **8.1 test 1** is in `DepositSeatsTest` without the count (`twoBodiesSplitOneVeinFromOppositeSidesAndBothMineItOut`);
  "ends `done` with 12" needs steps 5 and 6. `ClaimedWorkTest.twoBodiesShareOneTree` passes unchanged; its two columns
  do not touch, so they are two deposits and not one split by side as 8.2 has it.

### 9.2 As built in step 5

- **Pool.** `WorkPool` holds each body's piece (`DEPOSIT`, `BULK`, `FIND`) and tells `job_piece`, `job_deposit_done` and
  `share_done`. Raw wants (those with a Gather step) are given whole to every body and no longer go through
  `WantSplitter`; crafted wants still do. `takeOver`, `helps`, `share`, `smallest`, `MIN_MORE` and `turn` are gone.
- **Choice (4.3).** In `MineTargets`: an unworked deposit known anywhere in the book first; then `FIND` only when the
  team's shortage minus what the known deposits cover is above 0; then `join`, with distance in the rank; then wait
  (`candidate_claimed`, with `share_done` when another body holds a piece). A piece is also told when a body breaks
  a block from where it stands.
- **Walk claims.** A walk on a vein claims its first cell only (a tree and bulk keep all), so a second body on a small
  vein is not starved by 8 claims.
- **Piece size.** `GatherWorker.decide` sizes each raw want of the request to the body's piece before anything reads
  it: what the body holds plus `WorkPool.size` of the team's shortage. The satisfied check, the plan and `giveUp` all
  see the same number, so a body whose team holds the count delivers what it has and plans no more. Sized only in the
  plan at first, `giveUp` planned the whole want and two bodies of a refill sat on `candidate_claimed` at 65 of 64
  (`g6ARefillStaysOnItsSite`, `TeamTest.whatTheTeamHoldsIsDeliveredWithoutDiggingMore`). A help quota (an item not in
  the request) is the body's own to bring whole and is not sized.
- **Work in hand.** A free body takes no new deposit, and none in reach, while the deposits other bodies sit on are to
  give at least what the team is short of (`DepositBook.coming`); it joins a vein of theirs or waits. Without it a
  second body started a tree the first one's tree already covered
  (`DepositSeatsTest.aFreeBodyStartsNoTreeWhileTheTreeAnotherFellsCoversTheShortage`).
- **Stop.** `GatherJob.cover` wraps every body up when a raw want's shortage (against the whole request, so a group and
  its member are not filled by the same logs) is 0. Breaks and trees under way finish, so a count can be passed by one
  per body (sand 64: up to 66; `ClaimedWorkTest.twoBodiesShareOneTree` 64 or 65). Deliveries hand over everything held
  of the wants.
- **G3 ticks, main and step 5 (1/2/3 bodies).** Ore 6809/4444/3007 -> 6809/3360/2575. Stone 7590/3769/2740 ->
  7590/3871/2747. Logs 23381/11489/7813 -> 23381/11765/8067: still 2 to 3% slower with 2 and 3 bodies. The work-in-hand
  rule does not change these numbers, so the extra felling in the grove comes from another path; open. The 2-body ore
  before-number in 9.1 (3355) did not reproduce at the start of this step (4444).
- **Done while others work.** A settled body (that gave up on nothing) says `share_done` once while the job goes on,
  piece or not, through the same once-per-stretch set as the idle word; being given work again re-arms it. Step 5
  first dropped this with `takeOver`, and live `raw_iron_two` (`20261203T173428263093Z`) failed its standstill check:
  the first body held the 8 raw iron and stood 45.6 s, saying nothing, while the second brought down the acacia it had
  begun for its kit's logs (`TeamTest.aBodyDoneWhileAnotherFinishesItsTreeSaysSoOnce`,
  `DepositSeatsTest.aDoneBodySaysSoOnceUntilItIsGivenWorkAgain`).
- **Not built.** HELP into the pool (8), `grab_ores` (8b). `DepositSeatsTest.shareDoneIsSaidOnceUntilTheBodyIsGivenAPiece` covers the `share_done`
  re-arm.

### 9.3 As built in step 6

- **One place.** `WorkPool.finishing(body, want)`: the request has `finish_deposits` (default true, a non-boolean is
  `bad("finish_deposits")`), the body is seated on its DEPOSIT piece of the want, and it has broken a block of that
  deposit (`Deposit.started`). `WorkPool.size` (a finishing body's piece is its whole side, not the shortage),
  `GatherWorker.wrapUp` (a finishing body is not wrapped up), `GatherJob.tick` (not reassigned to nothing) and
  `MineBlocks.advance` (no stop at the count or step count) all read it; nothing else decides it.
- **Unstarted seats go.** At the count a body seated but not started is unseated (`DepositBook.unseatUnstarted`) and
  settles; BULK, FIND and animal pieces wrap up at once. The job is `done` when every worker is settled.
- **Surprise: the last drop.** A finishing body whose side is spent now collects every drop lying (`collectingAll`);
  the usual rule leaves drops past the near radius when nothing is lacking, which left the last log of a line behind.
- **Surprise: two wants, one vein.** `cover` fires per want; a body finishing a vein for want A was wrapped up when
  want B (also gathered from it) was covered, depending on the want order. `wrapUp` now asks `finishing(body)`, whatever
  want the piece is of.
- **Assertions changed.** With the count passed, started log veins and trees are mined out, so
  `ClaimedWorkTest.twoBodiesShareOneTree` allows 64..66 logs and `TeamTest.aGroupAndItsMemberAreBothFilled` expects 6.
  `FellTreeTest` log-by-log cases and `DepositSeatsTest.bodiesAreUnseatedWhenTheTeamHoldsTheCountAndVeinIsLeft` run
  with `finish_deposits` false, since they test the stop at the count.

### 9.4 As built in step 7

- **Where.** `CraftSplit.divide` (replaces `WantSplitter`; `WantSplitterTest` is deleted, its `Wants` cases are in
  `WantsTest`). `GatherJob.divide` gives it a `Unit(cost, perCraft)` per body and crafted want from `unit`: the
  body's own `planFor` one unit from its inventory; no unit when the plan has `missing` or the want is in the worker's
  `lost`. `perCraft` is the `resultCount` of the last step that outputs the want (one for a gather or a smelt).
- **Rule.** Owned parts are kept first (largest owner first, as before), even by a body that cannot make more. The rest
  is split in whole crafts among `min(makers, crafts)` bodies by plan cost, the extra crafts to the cheapest; the last
  portion is capped at what is wanted. One body in the job skips the planning.
- **No body can.** The first body by id holds the whole want, so it is lost with a reason from its own plan and
  `missing` still reports it (otherwise nothing would be lost and the job would end without a reason).
- **Free-body re-split.** The split is redone on join, leave and a collected batch, as before; a body's owned part (inventory
  and furnace batches) is never cut. An item between ingredients and result is not counted (a craft is one tick).
- **G5.** 6 furnaces / 3 bodies now 2/2/2, so the maker no longer waits on `help_coming` and the chest delivery
  succeeds; `g5HelpForOneFurnace` keeps `help_coming` covered. HelpDesk is unchanged.

### 9.5 As built: re-offering

- **Trigger.** `GatherJob.reoffer`, each tick when no allocation is pending: a body is free when it is settled, has
  nothing lost and is not a help body, and the team still lacks something. It runs `CraftSplit` again (`allocation()`,
  the same call `allocate` uses) and reassigns everyone (`GatherWorker.reassign`, so a shrinking body keeps a serving
  walk) only if a free body's share of a crafted want would grow, that is, it is given at least one whole craft. A
  memo of each body's settled state, owed share and shortage keeps an unchanged situation from being re-split every
  tick. A body that takes work is re-armed (`WorkPool.working`) and says `share_done` again only when done again.
  Event `job_reoffer {free, shares}`.
- **What a body makes is its own.** `owned` did not count a craft under way. It does now (`CraftItems.making`, from the
  start of the craft action until it lands; a smelt was already counted from the load, by `Batch.output`). So the maker
  of a craft that is about to land never has it moved. This replaces the "a craft is one tick" note in 9.4.
- **Tests.** `ReofferTest`: six furnaces, two bodies, the far one slow to begin: done in 880 ticks against 2159 without
  the re-split (the near body crafts all six); a craft under way is not taken; a split that moves nothing is not made;
  `share_done` is said once, after the offer. `CraftSplitTest.aFreeBodyTakesNothingBelowWhatAnotherOwnsAndIsMaking`
  is the unit case. G3 and G5 ticks are unchanged (no free body there has an unbegun craft).
- **Materials are committed.** What a body holds toward its crafts is its own (design 6), so the owned pass of
  `CraftSplit.divide` keeps, besides what a body owns (inventory, furnace batches, the craft under way), the whole
  units it can make from inputs already in its inventory. `GatherJob.makeable` asks the planner: the most units of the
  want whose plan has no `missing` and no Gather, Hunt or Shear step (a binary search over `GatherPlanner.plan`, minus
  the units already under way). It is the `committed` parameter of `CraftSplit.divide`, so `allocate()` and `reoffer()`
  both see it. `unit()` then costs the next unit beyond them, its search bounded by what is left of the want.
  `TeamTest.onlyOneSharedTableIsPlaced` and `aTableFarFromTheSharedOneIsPlacedAndTakenBack` keep planks for exactly half
  of 64 chests each on a map with no trees; the first body done is no longer offered crafts it has no materials for.
  Regression: `ReofferTest.aBodyIsNotStrippedOfCraftsItHoldsTheInputsFor` (two bodies with planks for 32 chests, no
  trees, one slow: each crafts its 32, no re-offer), unit case
  `CraftSplitTest.aBodyKeepsWhatItCanMakeFromWhatItHolds`. The furnace example now ends in 880 ticks (2159 without
  re-offering; 410 before `unit()` costed the next unit instead of the first, which had made a body holding finished
  furnaces look free).
- **Wired.** Crafted wants only: the other 4.6 news is covered below.
- **Already covered.** A body leaving or dying: seats and claims are released and the job reassesses
  (`DepositSeatsTest.aBodyThatLeavesAndAJobThatEndsGiveUpTheirSeatsAndClaims`, `TeamTest.aBodyJoinsAndLeavesMidJob`,
  the death cases in `GatherJobTest`). A crafted want un-met by a death goes through `reassess` and `allocate`.
- **Not needed for raw wants.** A body that is waiting for a piece is not settled: while the team is short of the
  count its open set is non-empty and it asks the pool on every decision, so a deposit noted or merged, a piece
  released, or a want made short by a death reaches it with nothing added (`shareDoneIsSaidOnceUntilTheBodyIsGivenAPiece`
  covers the re-arm). A body is settled only when the team holds the count, and the job then ends; a try to build a
  test where a raw want fell short again after that showed the job already done.

## 10. Risks

- **Large ore veins.** The deep iron and copper "large veins" run to hundreds of blocks with raw-ore blocks mixed in.
  With finishing on, a body that starts one mines it all. That is the owner's rule; it can make a 96-iron job carry
  several hundred. Decided: finish them (section 11.4).
- **Inventory.** Finishing can fill a pack. Deliver mode empties it; without a chest the existing `inventory_full` end
  applies and the job keeps what it has.
- **Straight-line sides.** Sides use Euclidean distance, not path length; a side behind rock may be slower for its
  owner. `Rejected` moves unreachable cells to the other side, so it cannot strand a cell.
- **Claim hold.** Claiming eight candidates at walk start holds cells the walk will not reach. Released on arrival;
  the lapse of `StepBoard` claims covers a body that dies mid-walk.
- **Coverage optimism.** A vein counted as covering the want may turn out to be slow to reach. Joiners then wait on
  `candidate_claimed` instead of exploring; `Rejected` drops such cells from coverage after one failed try.
- **Step 5 is the largest.** It removes the share model for raw wants in one go. Splitting it further would leave two
  paths for the same want, which the owner ruled out.

## 11. Owner decisions (December 2)

1. Clay and sugar cane are bulk.
2. With `finish_deposits` off, a tree already started still comes down whole.
3. Intermediates finish their vein too (section 6); the extra is kept.
4. Large ore veins are finished, with no size cap; `finish_deposits: false` is the switch for when time matters.
5. HelpDesk stays, as the pool's last piece. `share_done` keeps its name.
6. Ore on the way is grabbed by default (`grab_ores`, 5.1).
