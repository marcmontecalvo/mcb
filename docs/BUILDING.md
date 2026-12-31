# Building

How one or more bodies turn a schematic into blocks in the world. The code is the `building` unit
(`com.vulpine.mcb.core.build`), started in the mod by
`mcb-body/src/main/java/com/vulpine/mcb/body/BuildJobs.java`. The full interface, with every rule and
event, is in [mcb-core/building/API.md](../mcb-core/building/API.md); materials are in
[mcb-core/supply/API.md](../mcb-core/supply/API.md). This page is the overview. What has been proven is
in [STATUS.md](STATUS.md), and what is next is in [ROADMAP.md](ROADMAP.md#building).

## Principles

- **The goal is "the world matches the template".** The job compares the world with the template
  instead of ticking off a list, so it survives interruptions, a person helping, mobs, explosions and
  falling blocks.
- **Game knowledge comes from the running game.** Items, drops, recipes and block behaviour are dumped
  from the game into the knowledge pack ([KNOWLEDGE_PACK_FORMAT.md](KNOWLEDGE_PACK_FORMAT.md)), not
  typed in by hand.
- **Nothing is guessed.** A block or recipe that no code handles is reported.
- **Abilities are never restricted.** A builder walks with every ability. The job adds only the cells
  that must not be touched and the items that must not be spent.

## The template

`src/mclab/schematic.py` converts a Litematica `.litematic` file to the build file the mod reads. Sponge
`.schem` and vanilla structure `.nbt` files are refused with a clear error.

**Copper is waxed.** Bare copper turns darker by itself, so the converter puts the waxed block in its place (`schematic.wax_copper`) and
lists what it changed under `waxed`. Fully oxidized copper cannot change any more and stays as drawn. Copper items in chests are left alone.

**The ground a schematic was cut out with.** A base is often saved with the hill it stands on. When natural ground is at least three
layers deep and a quarter of the blocks, the converter leaves it out (`src/mclab/terrain.py`): those cells become
`minecraft:structure_void`, "what is there stays", and both builders neither dig nor place there, nor does the site preparation
level them. `--ground keep` builds the ground too, for a design whose terrain is part of it; `--ground leave` leaves out a thinner
layer as well. What stays in the template: everything built, stone walls standing on the ground, ponds the build lines, the air in
and close round the build (cellars are dug), and ground above the surface that something built stands on. The hill's trees go with it,
unless something built touches them, and so do its caves and the skin of slopes below the surface. Torches, glow lichen and pumpkins do not make a cave part of the build. Chorus plants, cacti and nether wart keep the block they grow on.

The build file then says which layer the surface is in (`ground`). Set the origin so that this layer is level with the ground there:
origin y = height of the top ground block - `ground`. The ground has to be as deep as the cellars; the dome's go 14 layers down.

**Size.** A template may have 16.7 million cells, 512 to a side, and a request 8 MB. A job keeps some bytes per cell of the box and
some hundred per block still to place ([IMPLEMENTED.md](IMPLEMENTED.md), "Templates of millions of cells").

A build order names the template, its `origin`, a `rotation` (0, 90, 180 or 270; default 0), a `mirror`
flag (default off), and a `margin` of ground round it to prepare (0 to 16; default 1). It can also carry
`until`, `scaffolds`, `protected_cells` and `furnaces`.

## One job, any number of bodies

Each template has one shared `BuildJob`. Bodies and people can join or leave at any tick; the job never
splits into one job per body. Another job's cells are waited for, with no timer, and the wait is
reported. A finished build stays owned, so later jobs do not dig into it, until it is released. In a build that outlasts the server
(`survives_restart`), a bot that dies while others build on comes back and helps again.

## Phases

A build goes through `materials`, `site`, `structure`, `details`, `cleanup` and, with animals in it, `animals`.

1. **Materials** counts what the template needs against what the crew holds.
2. **Site** takes down whole trees, cuts and fills the ground, and clears leaves. Once it has passed it
   is not entered again. Its milestone is `site_ready`.
3. **Structure** places the blocks that hold the build up. Its milestone is `structure_done`.
4. **Details** places the finer blocks, doors last, and does the uses (such as tilling dirt).
5. **Cleanup** takes down every scaffold and temporary block. The milestone is `built`.

`until` can end the job after the site or the structure.

## How a builder picks its next task

Every tick a builder takes the best task it can do from where it stands. If there is none, it walks to
a stand that covers its part of the build. If there is no such stand, it fetches materials, then fetches
ahead, then waits.

**Parts.** With several bodies the ground is shared out by the work left on it. A body that was asked for a part (a side,
upstairs, downstairs, the roof) does what is ready of it before anything else, and nobody else is given it meanwhile. It is a
wish and no fence: until there is a roof to build it helps with the walls, and a body with nothing else to do helps on the roof.

**Nothing to do.** An idle body picks up what fell and, with only the last few details left, takes down scaffolding more than 6 blocks from them that no
way of a teammate goes over (`LastWays`): the only tower up to the roof stays, however far off it stands. After
5 seconds without work it walks to the material chest nearest the house and waits there. It places nothing on the way and turns back for work, but not to shut the door it went through.

**Room.** A body with nothing to do leaves a stand that a teammate needs, and the rungs under it. The teammate asks for it
from wherever it is.

Bridges, towers and temporary blocks are used only when nothing else can be done, or when the next work is a walk of 48
steps or more and a tower for a cell the body has the block for stands less than half as far
([SCAFFOLDING.md](SCAFFOLDING.md)). Without scaffolding a builder pillars up on spare dirt or cobble and digs itself down again. A cell that has been closed in is reached by taking out a neighbour
and putting it back, whether a block is missing there or a wrong one stands in it. A body that has shut itself in walks out, or breaks out through at most two of the
build's own blocks, which are then placed again.

**Wrong blocks**, such as what a person put down beside the drawing, are taken out like any other work: with a tool that is
fetched or made when nobody carries it, and from a tower when they are high up. One that nobody can take out holds up nothing
else. The build then ends `stalled`, with the cell and the tool it takes.

A cell that fails is set aside for the whole crew, for longer each time, and comes back at once when a
block near it changes.

## Large sites

A site can be far wider than one walk search looks at (2,500 cells; the mansion is 169 by 142 and has four floors).

- **What the crew knows together.** The ways out of the site (`WaysOut`), the places that have none, and one map of the
  walks on the site (`SiteWalks`), made again after 100 ticks at most when blocks have changed. A body that can walk out
  and in again gets to all that is on the map and to nothing else, so it does not look for its own walk to a far cell.
- **To another floor a body is led.** Its own search runs for the goal as the crow flies and looks at everything under it first.
  The crew's map has the short way (`WalkFlood.between`), and the body walks it in legs of 12 cells (`WayLegs`).
- **A long way up is made short.** Before a walk of 100 cells or more to a higher floor a body looks for a place beside where it wants to
  go, puts a column of scaffolding up there and climbs it (`Lifts`). The crew keeps it until the clean-up. Inside the building the
  finished floors are in the way, so it works from the ground up and in open shafts only. A load leaves room for scaffolding.
- **Nobody is shoved off.** A body waits while somebody stands on a narrow spot on its next steps (`RouteMotor.shovesSomebody`).
- **All zones are looked at.** A body goes through the parts of the site a few each decision, from where it stands, until
  it finds something to do or has been through them all, before it goes back to the chests.
- **A walk is weighed by what it gains.** For the structure of a wide site each walk is worth the blocks it leads to against the ticks
  it takes (`Trips`): another floor counts the way to the stairs, and finishing a zone's layer counts extra. (Going to
  the boxes before the bag is empty was tried with it and gained nothing.)
- **A zone is searched in parts** of 24 blocks, the nearest first, up to the first part that has a stand (`Trips.parts`).
- **One reading of the world per decision** (`WorkReach.inOneWorld`).
- **Plans look only so far up.** Of a build with more than 20,000 blocks of structure left, a plan holds the lowest layers that have as many
  (`LiveRows.limit`); what lies above is counted in the bill and in what is left, and comes in as the layers below fill, or when nobody
  finds anything to do.

- **Openings and dig-ins.** What the build itself has shut in is reached by taking a few of its blocks out and putting
  them back: one opening per part of the site at a time (`Openings`), or a body digs its own way in (`DigIns`), for a
  tank in a closed attic as much as for a post in a sealed room. Only blocks that come out whole count, leaves among
  them when somebody has shears, and only where a way can lead.
- **What nobody can reach holds up nothing.** A cell found without a stand three times is stuck (`Deferrals.stuck`): it is
  still looked at, less and less often, but details no longer wait for it. When everybody idles, what is left of the
  structure is stuck at once, then what is left of the details, so that the doors go in last and the build ends.
- **Scaffolding that is out of reach waits for the clean-up.** Until then no tower goes up to take another one down. In the
  clean-up a way out that was put up and taken down twice in one place stays the third time (`WaysOutLeft`): a balcony that
  only scaffolding leads off cannot be left without one.
- **A build that has given cells up still puts back what it takes out** on the way to its last scaffolds.

The slowest stretch is the last of the walls: thousands of roof blocks wait for a few dozen cells that lie far apart.

## Materials

Each job has one ledger over everything the crew holds, in packs and in chests
([CREW_MEMORY.md](CREW_MEMORY.md)). Builders reserve what they are going to fetch, take no more than the
job still needs, and craft or smelt on the way when the parts are there. A shortfall is reported once
per item.

### Materials handed out in shulker boxes

A bot that is handed filled shulker boxes carries them to the site, sets them down in rows beside it and builds from them, as a
player would. Boxes the drawing itself asks for with their contents are left alone. While one is still carried, what the
build is short of may be in it, so nobody goes looking for it elsewhere. Boxes that find no place are reported
(`job_boxes_kept`). They stay where they were set down when the build is over, and a build that goes on after a restart
knows them.

On a wide site the boxes go up with the work (`Haul`). Once it is 12 blocks over them, a body that has loaded its bag at the boxes takes
up to two along (`TakeBoxes`) and sets them down on the floor it builds on. Which ones is a matter of the trips down they save: one for
each kind the next layers lack, however little of it, one for every 256 of what there is much of, and one for food when there is none
up there. That is weighed against the handling, so the higher the work the less a box has to hold. They are set down there,
where the drawing has air and all four sides stay open. They are temporary blocks there. In the clean-up they are carried down again.

### What a missing block holds up

A zone (8 by 8) goes up layer by layer: what is missing low down goes in before what is above it. On a wide site a missing block holds only
the layer right over it, and only while it can be placed itself (`PlaceRules.layersHeld`). One that nobody found a way to three times holds
nothing. A walk to the last blocks of a layer counts what goes in as soon as they are there (`Trips.waiting`), not what still hangs in the air over them. Before that, 149 blocks of the live tower were open to
ten bots while 3,695 waited for one to four leftovers far below (December 30). With four layers held the bots of the giant
base still walked for 70% of their time, some a minute for one block; with one, and the shorter count, they place twice as much in the simulator
(December 31).

### A bag full of what goes in later

On a wide site a load has to be worth the way (`Supplies.worthTheWay`). What a body carries for floors higher up fills its bag, and
then there is room for a block or two of what goes in next. Such a bag is packed anew, in the order of the build
(`Assignment.refill`): what is not in it goes back into a box. Under 64 things nobody sets out, unless that is all there is to bring.
On the live tower 251 of 378 visits had moved two things or fewer before (December 30).

## Water and lava

Cells that hold a fluid and touch each other are one basin. It is poured once its floor and walls stand,
bottom layer first. A basin that the build closes in on every side is full before its lid goes on. A waterlogged block is placed dry and then poured into, and counts as done only when
its water is in.

Two water buckets are enough for any amount of water when the template has a cell with two water
neighbours: those two are poured first, the cell between them becomes a source by itself, and the empty
buckets are filled there from then on. A template whose wet cells never touch needs one bucket per cell,
and lava always does. The bodies keep their empty buckets while there is water left to pour. A cell that
should have filled by itself and has not is poured before the job calls itself blocked.

## Contents and signs

A build file says what its containers hold, what its signs say, and which exact item a block is placed from
(a patterned banner, a pot with sherds): [KNOWLEDGE_PACK_FORMAT.md](KNOWLEDGE_PACK_FORMAT.md). The materials
list counts all of it, down to a sign's dye, glow ink and honeycomb.

- **When.** Once the structure stands, with the details. A hopper, and whatever stands over one, is filled
  when nothing else is left to do: until its redstone holds it, what goes in runs straight through.
- **Slot by slot.** A body carries up to nine slots' worth at a time and puts each item in its own slot. A slot
  that was seen to hold its items is done for the job, whatever a hopper or a furnace does with them later.
- **What stood already is looked into first**, and a sign read, before anybody fetches anything for it.
- **Signs** are written one side at a time from in front of that side: the words, then dye, then ink. Wax goes on
  last, when both sides are right, because a waxed sign takes nothing more. A sign waxed with other words has
  to come down first; the job does not do that.
- **What the stock lacks** does not hold up the rest: the other slots are filled and the shortfall names the item.
- **Special items are yours to bring.** Patterned banners, pots with sherds, named and enchanted items are fetched, never
  made. The job names them when it starts (`special_items`), uses the ones the chests hold, and builds everything else.
  What nobody brought is left out, with whatever hangs on it, and listed at the end by cell (`special_left`,
  `special_held`); the build is still `DONE`. A plain block never stands in for a special one.

A chest the crew remembers from before the job is looked into again as soon as something is short, and before
anybody goes to gather. A body turns to the very sixteenth a sign, banner or head has, and hangs a sign on two chains
without sneaking, as the game asks. Half a double chest goes down as a single chest and joins when its other half is
put beside it. What a block only shows because it is filled, used or powered (a record in a jukebox, a lit furnace, an open
barrel, a hopper switched off) never makes it wrong.

## Frames, paintings, armor stands and minecarts

What hangs or stands in the build is in the same file, each thing with its cell and with what belongs in it or on it.

- **When.** Last of all, one thing at a time per cell: the walls, the details and what goes into the containers come first.
  A crew looks at what hangs and stands there once a second, because no block change tells of it; what somebody knocks down
  goes up again.
- **How.** From within three blocks, as far as a player reaches a thing that is no block. The body puts it up, then uses the
  item, each piece of armor or the cart's load on it, and turns a frame until the item points right. It sneaks while it puts
  a thing up, so that a barrel or a chest behind it stays shut. A stand looks at whoever puts it down, so the body turns
  to match.
- **Paintings.** Which picture comes up is the game's choice among the largest that fit. Another one than drawn stays and is
  named in the snapshot (`other_pictures`); the job does not try again.
- **Carts.** A cart that stood there already is looked into before anything is fetched for it. Once seen on its rail it is
  done for good, since it may roll away.
- **Not built.** Loose items on the ground.

## Animals and golems

They come when all else is done (phase `animals`): an animal in a pen with a gap walks off. One body brings them one at a time,
the others stand by (`com.vulpine.mcb.core.build.herd`). The build file says who lives where
([KNOWLEDGE_PACK_FORMAT.md](KNOWLEDGE_PACK_FORMAT.md)); an animal belongs in the pen, room or pool round its cell (`Pen` in
`mcb-core/reach`), not on the cell.

- **Who is there already counts.** Each living animal in the pen counts for one that is drawn. Once there, it is done for good.
- **On a lead, or behind food.** The body looks for the nearest grown one within 64 blocks that is nobody's: no name, no lead, not
  tamed, not fenced in. It leads it home, or without a lead holds food it follows (cow, mooshroom, sheep, goat, pig, chicken, rabbit, bee). It
  waits for one that falls behind, stops before the gate until the animal is at its heels, opens the gate and goes in, shuts it once the animal is in, takes it on to the
  far end, so that it does not stand in the way out, and takes the lead along for the next.
  One wider than a block (a horse) is led a few blocks at a time, and only where two blocks side by side are free (`WideWay`).
- **Breeding.** With two grown ones in the pen and food in the chests, more are bred. The body goes well inside and shuts the gate before it feeds them. The
  young of two sheep of different colors may have either or a mix; without the dye it is `not_treated`.
- **Colors and pets.** A sheep is dyed, and a wolf or a cat that was somebody's is tamed. Coats, spots and climates are the game's choice.
- **Golems** are built from their blocks in the pen: a snow golem from two snow blocks and a carved pumpkin, an iron golem from four iron blocks and one. The blocks
  are laid out on the floor, which wakes a golem as well as standing up: from the floor nobody sees the top of a standing one, where the pumpkin goes.
- **Whom nobody can bring** is left to the owner and named with its cell and the reason (`animals_left` in the snapshot, event
  `job_animals_left`; a companion names them in `left_for_you`). The build is `DONE` all the same.

- **Snow** that a snow golem leaves within 24 blocks of its cell is not cleared away. **A gate** that is drawn shut is right either way round: whoever
  opens it from behind turns it.

| Reason | Meaning |
|---|---|
| `none_near` | nobody's animal of that kind within 64 blocks |
| `no_lead` | no lead in the chests nor the parts for one (five string make two), and no food it follows |
| `no_gate`, `gate_too_narrow`, `no_room` | the pen is shut without a gate or door; a horse, a donkey or a camel needs a double one; there is no room at the cell |
| `missing_blocks` | the golem's blocks |
| `yours_to_bring` | no lead takes it there: a skeleton horse (only a lightning storm's trap has one), a villager, a turtle |
| `comes_by_itself_or_in_a_bucket` | squid, fish and the like |
| `not_treated` | it came, without its color or untamed |
| anything else | what went wrong the second time (`does_not_follow`, `does_not_come_in`, a walk's reason) |

## Fire, portals, candles and plants

What no single click makes is made the way a player makes it. The rules are `com.vulpine.mcb.core.tend` (unit
`mcb-core/base`), shared with the creative builder ([CREATIVE_BUILDING.md](CREATIVE_BUILDING.md#blocks-that-no-click-makes)):
candles, pickles, eggs and snow are stacked, candles lit with flint and steel, crops and tall plants grown with bone meal. The
shortfall and the material list count the bone meal and the candles, and name the flint and steel.

- **Fires and portals come last.** A portal is struck once its obsidian frame stands, by a body that is not in it. A fire is
  lit once; one that burns out is not lit again.
- **Plants under water** are planted by a body that wades in while the basin fills: the next layer of water waits for
  what can still be planted in the one below.
- **Trees are grown** from a sapling with bone meal, not copied leaf by leaf. The import lists the trees that look like the
  game's own (oak, birch and jungle with one bare trunk); wherever such a crown may reach, a log or a leaf is right. Trees
  somebody shaped by hand are built as drawn. To have every tree as drawn, import with
  `mclab schematic convert <file> --trees drawn`. The creative builder always builds them as drawn.
- **Vines** go up where a wall holds them. The lengths that hang free are left out, since they grow down by themselves.
- **What stays undone is named.** `not_tended` in the snapshot gives the cell and why: `no_frame`, `no_support`, or `barren`
  after 40 bone meals that did nothing (something stands in the plant's way).

One thing a crew cannot do yet: plant the floor of a basin three or more deep with straight walls, where no stand reaches
the floor. It ends as `no_stance`. A basin that slopes anywhere is fine.

## How a build ends

| End | Meaning |
|---|---|
| `DONE` | The world matches the template, but for special items nobody brought, and the scaffolding is gone, or `until` was reached |
| `FAILED stalled` | No body is left on the job |
| `FAILED blocked` | Every cell left has no place to stand, and nothing has changed for 60 ticks |
| `FAILED shut_in` | As `blocked`, but all that is left is a body that nothing gets out |
| `FAILED site_blocked` | Something in the build's area must not be touched (a protected cell, somebody's container): the job stops before any work and names each cell. Or the ground cannot be prepared |
| `FAILED site_unknown` | The ground has not been seen |
| `CANCELLED` | Someone stopped it |

To find out why a build went wrong, start with [BUILD_DEBUGGING.md](BUILD_DEBUGGING.md). The snapshot
names the phase, the current stop, the shortfall, the waits, and each deferred cell with its refusals.

## After a restart

A build goes on where it was after the server stops, restarts or crashes, if its request says `survives_restart: true`. An order
to a companion always says so. A lab run does not, since its arena is wiped. It holds for this builder and the creative one.

- **What is built is not saved.** The world shows it, and the build looks again. What is left to fetch follows from that. The
  record holds what the world cannot show: the site, the request, whose the temporary blocks are, the ground that was dug out,
  the chests filled once, the fires that were lit (they may have gone out), the plants bone meal does not help, what cooks in
  the furnaces, and the time spent.
- **Where.** `mcb-projects/` in the world folder, two small files a build: the request, written once, and the progress, written
  with every world save. After a crash the world and the record are both back at the last save.
- **Who goes on.** The bots that worked on it, known by name. When the last one leaves, or the server starts, the build waits
  (`parked` in `GET /jobs`) and goes on when the first is back; the others join as they come. It waits without a deadline.
- **What ends it.** Cancelling it, taking its bot out of the fleet, or the death of its last body, as for any build. A record
  that cannot be read is renamed and the reason is in the server log.

Not saved: a job still waiting in the queue, and loose drops on the ground. After a crash a chunk can be a little newer than the
record; the build goes by the world. `scripts/check-build-resume.py` stops and then kills a server of its own under two builds.

## Running one

`scripts/run-build.py` runs a build in the lab, from a schematic or from a saved checkpoint
([LAB_OPERATIONS.md](LAB_OPERATIONS.md)). On the play server a build is an order to a companion
([COMPANION.md](COMPANION.md)).

## Not supported yet

- **An animal's name, saddle, armor and chest**, and bees moved in their hive: a plain animal is brought, a bee on a lead.
- **Redstone timing** ([ROADMAP.md](ROADMAP.md#redstone)). Repeaters, comparators and levers are set by hand, levers last
  ([REDSTONE.md](REDSTONE.md#how-the-builders-treat-a-circuit)); nobody waits for what power decides.
- **Other schematic formats**, `.schem` and `.nbt`.
- **Mod packs such as Create.** The plan is to treat a machine as a small structure the builder places,
  with a handler that loads it, waits and collects, priced like a furnace. First, the knowledge pack has
  to learn from the game which neighbour a block needs: today `needs_support` comes from a list of
  vanilla block classes, so a mod's block gets none.
