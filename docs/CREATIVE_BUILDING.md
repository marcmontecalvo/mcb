# Creative building

A creative body has its own builder: package `com.vulpine.mcb.core.creative` (unit `mcb-core/creative`), job kind
`creative_build`. It shares no code with the survival builder ([BUILDING.md](BUILDING.md)): it needs no
materials, scaffolding, footholds or walks. The survival builder is unchanged.

## How it builds

Every body that joined builds at once ([crews](#crews)). Each tick a body does one action, flies on, or places a block as it flies.

1. What is in the way goes first, from the top down.
2. Then the blocks go in from the bottom up, layer by layer, the nearest one that can be worked first.
3. For each it flies to a cell from which it can see the click that makes that exact state, and never closes itself or another in.
4. At the end they all fly home, every cell is read once more, and the job is done only when all of them match.

### What a body may do

As much as a player in creative, and no more (Marc, December 23):

- **Clicks:** at most one block a tick, 20 a second. `clickEvery(ticks)` slows that down; the game itself repeats a held button every 4 ticks.
- **Flight** (`FlySpeed`): half a block a tick along the ground, a little under the game's own speed without sprinting, and .375 up or down.
- **Reach** for placing: half a block more than in survival, as the game gives every creative player.

### Little flying, much placing

- **Placing in flight.** While it flies a body places what comes within reach, the lowest first and of those what it leaves behind
  (`placePassing`). Nothing that would block its own way, or that lies more than two above what it flies to.
- **The best stop.** The first place from which a cell can be worked is at the very end of its reach. The body flies up to four blocks on, to where
  the most is in reach for the ticks it costs (`vantage`).
- **Off before the last block.** With five blocks or fewer left where it is, a body sets out for the next ones and places those as it goes (`moveOn`).
- **A row in which each block holds the next** is left to the body that works beside it (`leftToNearer`).
- **Hanging and buried blocks near a body** are done before it leaves its plot (`workRound`), not at the end from across the site.
- **Where the time goes** is counted for each body, tick by tick (`Tally`), and is in the snapshot under `bodies.<id>.ticks`.

| Class | Does |
|---|---|
| `Air`, `Flyer`, `FlyPath` | where a flying body fits, following a path, finding one |
| `BlockMatch`, `Step` | is a cell right, and the next single action to make it right |
| `Hands` | can this step be done from this spot |
| `Spaces` | which air hangs together: is a spot open to the outside, how far is the flight there, does a block close a room |
| `Hopeless` | cells nobody in the open can work as things are, until something near them changes |
| `Detour` | temporary filler to place against, and digging in and repairing |
| `Lights` | fires and portals: when they are lit, and keeping the body out of them |
| `Layers`, `Shares` | the cells left, by layer and by plot, and how a layer is split between bodies |
| `Traffic` | who is flying where, so that no two bodies touch |
| `Tally` | what each tick of a body went into |
| `Progress` | the counts a snapshot reports, kept up to date cell by cell |
| `Basins` | when water and lava are poured |
| `Streams` | water that no longer runs as far as it is drawn |
| `Away` | the cells whose chunk is not loaded yet |
| `Turf` | grass that turned to dirt under a floor, and dirt that grass grew over |
| `Fittings` | what goes into, onto and beside the blocks: container contents, sign text, frames, paintings, stands and carts |
| `CreativeBuildJob` | the job itself |

## Crews

There are no roles, and nothing about the split is saved: it is worked out from what is left and where the bodies are.

- **Sharing the work.** Each layer is cut into compact pieces of equal size, one for each body, and cut again as the work
  goes on. A body works its piece of the next three layers, then helps with what is left of the others' pieces.
- **A wide site** (over 40 blocks long) is built in plots of 16 by 16 instead. A body takes the nearest free plot and builds it
  from the ground up, so it does not cross the site for every layer. When none is free, it helps in the one with the most left.
- **The whole site stays loaded** (`JobContext.hold`, `SiteChunks`), however far the bodies are from it. A chunk that comes in late is
  read then. The site is let go a minute after the job ends.
- **Not touching.** A body owns the air it is in and the next blocks of its flight. No other body gets a stretch that
  overlaps it, so they fly round each other or wait. Nobody places a block where another body is, or shuts one in.
- **Detours go in parallel.** A buried or free-hanging cell gets its dig or its filler from the nearest idle body, by length of
  the flight, while the others still build. A dig is planned as if everything near it were finished, because the others go on
  building there. When one of them gets in the way after all, the body lets go and the cell is tried again later.
- **Joining and leaving.** A body that joins gets a share at the next cut. What a leaving body had still to put back goes to another.
- **Tick time.** All searching in one tick, for all bodies together, comes out of one budget (`PLAN_CELLS`), and live it ends after
  20 ms (`within`). A body that is left out goes first in the next tick. A large plan is compared with the world over several ticks,
  and so is the map of its air (`Spaces`).

## When a cell cannot be worked yet

- **Nothing beside it makes that state.** A block counts as something to place against only when a click on it gives the
  wanted state (`ReachCheck.holders`). Two hoppers facing each other each need the other, and a bottom slab cannot go
  against a top one. A double slab may start with either half. When nothing is left to wait for, dirt is put
  beside the cell and taken out afterwards. A lever or a torch in the way gives up its place for that long, and a block far
  out in the air gets one straight line of dirt.
- **It is closed in.** The cheapest way through the blocks is dug and repaired. Filler is taken out by that way before it closes.
  Blocks that could only be put back with filler are gone round.
- **A door's hinge** is decided by the full blocks beside it, and by the click only when both sides are even
  (`DoorHinge`). A door waits until the walls allow the side it names.
- **What hangs on a wall** (torch, button, lever, ladder) needs a click on that very wall: the game tries the clicked block before
  it looks at where the body faces.
- **Somebody hovers in the view.** A stand is passed over while a body that stays where it is would be in the way of the click.
- **Two bodies in each other's way** at the same cell: after four tries one leaves it for now. An idle body that hovers in a view, or in a
  room that is to be closed, flies out of the building.
- **A block that is taken out again and again** for the sake of another is reported as `undone_again` after 40 times.
- **What failed is tried once more** when all else is done and nobody is in the way.
- A cell that still cannot be done is reported in `failed` with its reason, and the rest is finished.

## Blocks that no click makes

The rules are `com.vulpine.mcb.core.tend` (unit `mcb-core/base`), which the survival builder uses too:

- **Stacked:** candles, sea pickles, turtle eggs, snow layers and petals go in one, then more is used on them.
- **Set by hand:** repeaters, comparators, note blocks, levers, daylight detectors, cakes and composters go in as the game places
  them and are clicked until they match (`Dials`). What power sets (a lamp, a piston's arm, a powered rail) is not waited for.
  A full block that is missing from the end of a column goes onto the column where that is now, not where it is drawn (`Strokes.belongs`, creative builder only). Levers are
  thrown when all else is done, and TNT goes in after them; what gives a machine power waits for the rest of it and for
  the full hopper that holds it still
  ([REDSTONE.md](REDSTONE.md#how-the-builders-treat-a-circuit)).
- **Fence gates** are opened from behind, so that they swing the drawn way.
- **Lit:** candles with flint and steel. A campfire that should be out gets a shovel.
- **Grown:** crops, stems, berries and tall seagrass with bone meal. Tall grass is placed whole.
- **Fires and portals** are lit when everything else is done. A portal needs its whole obsidian frame, or the cell is
  reported as `no_portal_frame`. A fire is lit once, whether it keeps burning or not.
- **Roughly right is right.** An age nobody can see (cactus, cane, vines, kelp), which piece of a vine is its tip, a crop that
  grew further than drawn, and nether wart of any age all count as done. So does a vine with one of its drawn sides.
- **Grass under a floor may be dirt**, and dirt in the open may be grass: the game makes it so (`Turf`).
- The upper half of a door goes by its lower half. Old schematics name it wrongly.
- Half a tall plant in the plan becomes the short plant or nothing (`Halves`), and a vine that nothing holds is left out: it
  grows down from the one above (`HangingVines`).
- Trees are built as drawn, block by block. The survival builder grows them ([BUILDING.md](BUILDING.md#fire-portals-candles-and-plants)).
- Water plants and live coral go into water that is poured first ([below](#water-and-lava)).

## Water and lava

`Basins` decides when. A bucket is a `USE` step like any other, so crews, detours and filler work for it too.

- **Basins.** Wet cells that touch are one basin. It is poured once its floor and walls stand, bottom layer first. Nothing
  above it has to be there, so a pool is usually full before its room is closed.
- **Every source is poured, but for those that fill by themselves:** a water cell between two sources. The inside of a deep pool
  has nothing to pour against and fills that way, a ring at a time. What has not filled after 40 still ticks is poured, against
  filler if need be. Lava never fills by itself.
- **Waterlogged blocks** are placed dry and then poured into. Live coral is the other way round: it dies in the dry. A block of it that
  died before its water came is put in anew.
- **Flowing water** comes from its source. The cell counts as right while it has room.
- **A stream that stopped is made to run again** (`Streams`). Water looks where to go only when something beside it changes, so once
  a bot has dug under a stream and put the floor back, the rest of it stays dry. When all else is done, each place where water
  could run on gets a block of glass that comes out again, once. Water that runs over other water spreads to no side: there the glass goes
  under it until the stream has run on, and the water below comes back. What is dry after that is named in `dry_streams`.
- **Cauldrons** are filled with one bucket.
- Sugar cane waits for the water beside it, and seagrass grows tall once the water over it is in.

## Contents, signs and what hangs or stands

A build file carries these ([KNOWLEDGE_PACK_FORMAT.md](KNOWLEDGE_PACK_FORMAT.md)). What is done is kept by `Contents` in
`mcb-core/base`, which the survival builder uses too. Each is a `FILL` step on the block's own cell.

- **As soon as the block stands**, while its room is still open. A creative body has every item, so a container is filled in one
  visit, with the exact items (named, enchanted). Patterned banners and pots with sherds are placed from their exact item.
- **Hoppers and what stands over one** come last, when their redstone is there to hold the items.
- **A block over a chest** or a shulker box waits until that is filled: it would not open.
- **Signs** are written from in front of each side. One that is waxed with other words is broken and put up again.
- **Frames, stands and carts** wait for the block they hang or stand on and their own cells, paintings for the wall around them and
  the frames on it. They are looked at once a second, and what somebody knocks down goes up again.
  A cart comes last of all: it leaves as soon as its rails let it, and stops for good on a track that is not finished.
- **An armor stand on a trapdoor** or a slab comes down onto it from the cell above. The leaf of an open trapdoor beside it leaves
  the floor free (`ReachWorld.opensToFloor`).
  A trapdoor that lies across the stand, or across its way down, is opened until the stand is there, then shut over it.
- **Paintings** show the drawn picture: a creative body takes the painting of that very picture (`minecraft:painting/variant`). Where that
  one has no room it hangs a plain one, and the game picks. Another picture than drawn is named in the snapshot (`other_pictures`).
- **Animals and golems** are hatched from their spawn eggs when nothing else is left (`Livestock`, `Pen`): a sheep is dyed and a pet tamed in the
  same step. Who is in the pen already counts. A bee or a squid is hatched on the floor under its cell. One that finds no room is named in
  `animals_left` and fails nothing. The snow a golem leaves behind it is let be, and so is
  the dirt where a sheep has eaten the grass.
- **Water beside blue ice** is brittle ice in 26.4 the moment it is there (`Frost`). An older drawing's water counts as right when it has frozen.
- A dig goes round filled containers and walls with something on them where it can. What it does take out is filled again.

## After a restart

As the survival build ([BUILDING.md](BUILDING.md#after-a-restart)), with `survives_restart: true` in the request. The record holds
the cells outside the build to put back, what was filled, written and put up once (`Contents.save`), the fires that were lit, where the bodies started from and
the counts. It names no body, so another crew can go on with it. A bot that comes back with `keep_state` is in creative again if it left in creative. A fire that was lit and has burnt out is not lit again.

## Running one

Add `--creative` to `scripts/run-build.py`, with `--bots N` for a crew. `scripts/analysis/watch_build.py` prints progress, and
`scripts/analysis/check_house.py <run folder>` compares every cell of the finished world with the plan, states included.

`scripts/live-build.py` is for a long build on a server of its own (`MCLAB_INSTANCE`): it asks for `survives_restart`, starts the server again
when it is gone and brings the crew back, and after a crash of the computer goes on with `--go-on <job>`. What was built since the last world
save (at most five minutes) is lost in a crash. Tried on `house-large` with ten bodies, one stop and one kill
(`20261224T003457564229Z`): 1,227 of 1,227, every block right.

## Proven live

`house-large` on seed 31415926 with one body (run `20261223T123632738579Z`): 4:37 and passed, all 1,227 blocks
placed and nothing wrong. About 2:12 of that cleared 340 blocks of hillside; the house itself took about 2:20. Since
books go into chiseled bookshelves, the finished house matches its build file in all 4,410 cells (run `20261223T163204104752Z`).
Every facing of a hopper comes out as drawn, in creative and in survival (`hoppers.build.json`, 676 of 676 cells each).
Survival with three bodies takes about 11 minutes.

Crews on the same house and seed, on the MacBook on December 23, one or two runs each. No body touched another and no placement
failed because of one:

| Bodies | Time | Blocks placed of 1,227 | Tick time, p95 / most |
|---|---|---|---|
| 1 | 277 s | all | |
| 2 | 160 s, 158 s | 1,226, 1,224 | 5.6 / 45 ms |
| 5 | 83 s, 95 s | 1,225, all | 11.4 / 82 ms |
| 10 | 67 s | all, and all 4,410 cells right | 7.7 / 103 ms |

The blocks left out came from three faults in aiming: a look along the exact edge of a block, a flower that stands off the
middle of its block, and blocks that face the body. All three are fixed. With them, and with the item frame and the four
paintings in the file, two bodies took 172 s (`20261223T172215235837Z`) and ten 69 s (`20261223T172623349821Z`), every cell right.

**The mansion** (81,981 blocks on 169 by 142, flat lab world) with ten bodies, run `20261223T190332544345Z`: 19:13, every block
right and nothing failed. A tick took 6.8 ms in the median, 9.4 ms at p95 and 24.5 ms at most (means over 100 ticks), and starting the
job 0.3 s. The lab's setup before it froze the server for 3.5 s once. Against the file, 646 covered grass blocks are dirt, 8 dirt blocks
are grass, and the broken door halves and half plants are mended. The first run (`20261223T181517586604Z`) stopped gaining
at 80,650 blocks after 18 minutes; what it found is in [IMPLEMENTED.md](IMPLEMENTED.md).

**Since bodies place in flight** (on Caine, flat world, December 23, ten bodies each): `house-large` in 683 ticks, 34 s, every block right
(`20261224T023255299155Z`), and the mansion in 14,148 ticks, 11:47, every one of 81,981 blocks placed and none failed (`20261224T023350865162Z`).
Against the file it differs only in what is known from above, and in 28 cells of falling water (level 8 where the file has 9).

**The tower** (337,464 blocks) with ten bodies on the MacBook, December 23: 337,433 after 77 minutes, the last 31 in a second pass of
5 minutes once the fixes were in. Against the file, two unlit copper bulbs and one bamboo's leaves differ.

**The dome without its hill** with ten bodies on the MacBook, December 23 and 24, five passes, each going on from what stood:

| Pass | Blocks right | What ended it |
|---|---|---|
| 1, 110 min (`20261224T025002552608Z`) | 204,472 of 206,176 | Refused halves of double chests, and all that waits for them |
| 2 (`20261224T044112739534Z`) | 204,792 | Four banners on wall signs, hung again and again |
| 3 (`20261224T052737629266Z`) | 204,844 of 206,183 | A redstone clock: the crew waited for the world to come to rest |
| 4, 57 min (`20261224T060952749363Z`) | 206,166 of 206,169 | Did not end: it cut growing vines and mended what a piston moves |
| 5, 24 min (`20261224T072825680026Z`) | 206,166 of 206,169 | Ended by itself |

The total changes as the plan was put right on the way. Against the file, besides grass, bees and lamps, 45 cells differ: 31 of vines that
grow, 12 of machines that run, and two bricks where a stray armor stand is. The causes are rows 176 to 188 of the
[parity matrix](migration/FIX_PARITY_MATRIX_2026-12-07.md). A new job opens every container again, about 20 minutes here; `--go-on` does not.

**Both once more from an empty world**, ten bodies on the MacBook, December 24. The tower: all 337,464 blocks in one pass of 55 minutes
(`20261224T124533677014Z`), every block up after 51; its 57 lightning rods were waxed in a second job of 4 minutes (`20261224T164708595138Z`).
Against the file, two unlit copper bulbs and one bamboo's leaves differ. The dome without its hill, 206,169 cells, each pass a new job:

| Pass | Blocks right | What ended it |
|---|---|---|
| 1, 118 min (`20261224T134250316982Z`) | 204,967 | One cell that never had its turn, and a thousand hoppers and levers given up with it |
| 2, 35 min (`20261224T154235485905Z`) | 206,101 | A farm's water, over a floor of concrete powder |
| 3, 27 min (`20261224T161930320831Z`) | 206,126 (206,162 on the way) | The same: a piston's observer was put back again and again |
| 4, 24 min (`20261224T165206991415Z`) | 206,164 of 206,169 | Ended by itself |

The causes are rows 189 to 193 of the parity matrix. The server has 3 GB: it ran out of memory when a third job of this size started on it
while region dumps were read, though an ended job is not kept. Start it again between passes.

## Measured offline

Ticks until done, in the simulator, where breaking is quicker than live. `HouseTest` builds the house with each crew
and fails when two bodies touch. `mcb-core/gradlew -p mcb-core :creative:crewBench -Pcrews=10 -Pticks=30000` builds the mansion.

| Bodies | `house-large` | mansion | tower |
|---|---|---|---|
| 1 | 1,931 | | |
| 2 | 1,080 | | |
| 3 | 815 | | |
| 5 | 605 | | |
| 10 | 607 | 12,827 and 14,222 (11 to 12 min) | 58,652 (49 min) |
| 15 | | 9,107 and 8,977 (7.5 min) | 40,880 (34 min) |
| 20 | 657 | 7,354 and 9,260 (6 to 8 min) | 35,028 (29 min) |

Every block comes out right in all of them. Two runs of a plan differ in the last few dozen blocks, 98% is up at nearly the same tick.
Before bodies placed in flight (`main` at `7a7ffb29`), ten, fifteen and twenty took 20,826, 15,305 and 11,387 ticks for the mansion and 85,825, 58,327 and
45,381 for the tower. At one click in two ticks, ten need 21,683 for the mansion. **The dome without its hill** (206,176 cells to build or dig,
on ground 15 deep: `-Pground=15`, or its underground hangs in the air) takes ten 87,187 ticks, 73 minutes (before: 104,645), 98% of it after 60,437.
Its rails, hoppers and lit caves underground are the slow end. A tick on the tower takes 10 ms on average with ten bodies and 19 ms with twenty (p95 26 and 48 ms,
on a computer that ran seven other programs like it), the first after the plan is read up to a second, or three on the tower. `-Pleft=<file>` replays only the end of a build, `-Pbodies` prints what every body
is doing, and `-Dbench.out=<file>` keeps what is left every 10,000 ticks. A run in which nothing got done for 1,500 ticks prints `STILL`.

`fitted-room` (`tests/fixtures/schematics`) has every kind of container, sign and fixture, a planted pool and a pit of lava. One body
built it live in 62 seconds (run `20261223T165427491403Z`): all 1,152 cells right, and `scripts/analysis/check_fittings.py`
found all contents, signs, frames, stands and the cart in the saved world as the plan has them.

Water, contents and decorations included, ten bodies on the dome (1,796 containers and signs, 441 frames, stands and carts) take 1.6 ms a tick in
the median and 5.4 ms at p95, and on the half-built tower 3.1 and 5.2 ms (`BigCreativeBenchTest`, 1,500 ticks each, simulator).

## Not supported

- Lily pads, and cauldrons that are only partly full. Both are reported in `failed`.
- What the converter flags (posed stands, invisible frames, an animal's name or saddle), as in survival.
