# Gathering

How one or more bodies collect a list of items, from raw blocks to finished goods. The code is the
`gather` unit. The full interface, with every payload field and event, is in
[mcb-core/gather/API.md](../mcb-core/gather/API.md). This page is the overview and holds the owner's
decisions. What has been proven is in [STATUS.md](STATUS.md), and what is next is in
[ROADMAP.md](ROADMAP.md#gathering).

## The goal is an inventory

A gather order says what the team should hold, not what to do. `GatherPlanner` works out the steps
(mine, hunt, shear, craft, smelt, transform) from what the bodies hold now, and plans again as that
changes. Drops, recipes and tool rules come from the knowledge pack
([KNOWLEDGE_PACK_FORMAT.md](KNOWLEDGE_PACK_FORMAT.md)), and where to look for a raw item comes from
`knowledge/sources/vanilla-26.4.1.json`.

## The order

| Field | Default | Meaning |
|---|---|---|
| `want` | | The items and counts |
| `home` | | Where the search is centred |
| `explore_cap` | 64 | How far to explore (0 to 64) |
| `vision_radius` | 32 | How far a body looks for blocks (1 to 64) |
| `finish_deposits` | true | Mine out a vein once it is begun, even past the count |
| `grab_ores` | true | Mine ore that is passed on the way, though nobody asked for it |
| `seen_only` | false | Go only for blocks with an open side, not for ones buried in rock |
| `deliver` | | Bring the result to the base: `container` names a chest, `base` a place; with neither it is home |
| `protected_cells` | | Blocks that must not be touched |
| `keep` | | Items that must not be spent |
| `starter_tools` | true | Make the tools the job needs |
| `spare_pickaxes` | 3 | Pickaxes to carry |
| `carry_logs` | 16 | Logs to keep for tools and stations |

## One pool of work

A raw item is wanted by the team, not by a body. Each body takes one piece from a shared pool and comes
back for the next. A piece is a side of a deposit, some bulk, a search, or a wait for the others. No
new deposit is begun while the work in hand already covers what is missing.

| Deposit | What it is | How it is shared |
|---|---|---|
| Vein | Touching ore blocks with the same drop, diagonals included | By side: each block goes to the nearest body. Mined out once begun |
| Tree | One tree | One body, and it always comes down whole |
| Bulk | Stone, its variants, deepslate, dirt, grass, sand, red sand, gravel, moss, clay and sugar cane | Any number of bodies. Stops at the count |

Ground is not pitted: a block with an open side (a bank, a slope, the edge of what was dug) is worth 12 blocks more of a walk
than one whose taking leaves a hole, and on flat ground a layer comes off the top. Dirt is taken from grass blocks as well.

A field is cut plant by plant like bulk, but only what is ripe, and the body sows again what it cut.

`"deposit": "vein"` or `"tree"` in the sources file sets the kind. Ancient debris is a vein. It has `"dimension": "minecraft:the_nether"`, so a job in
any other dimension says at once that it is missing.
Nether gold and nether quartz have no source entry yet.

A body seated on a deposit it has not started gives the seat up when the count is reached. One that is
finishing a vein goes on to the end and collects every drop.

## Crafted items

Crafted wants are divided in whole crafts among the bodies that can make them, the cheapest first. What
a body already owns, is making, or holds the parts for stays its own. When a body runs out of work and
another has crafts it has not begun, the rest is divided again. A body with nothing left to do while the
others work says `share_done` once.

## Food

A hungry body with nothing to eat looks round. It takes the cheapest food in view: an animal, or a ripe field of wheat (for bread),
carrots, potatoes, beetroots or melons. When it is too hurt to hunt it harvests. With neither in view it fetches food from a
chest or a teammate, and then searches ring by ring for game. Fields are not searched for: they stand where somebody sowed
them. Berries and hay bales are not used as food.

## Tools and drops

A worn tool is replaced by the rule in [DECISIONS.md](DECISIONS.md) ("Replacing a worn tool"). Drops are
followed one by one, so a body knows which are its own. A drop that has sunk is left until it floats.

## Ore that is out of sight

A body sees blocks `vision_radius` around it and 48 up and down. When it needs an ore and sees none, it goes to the
height where that ore is most common and looks there (`OreHeights`, from the game's own ore data in `ores.json`; all 40
entries were checked against the 26.3 server jar on December 23).

| Ore | Height it digs to from the plains |
|---|---|
| Iron | 16 |
| Gold | -16 |
| Lapis | 0 |
| Redstone, diamond | -59, just above the bedrock |
| Coal, copper, emerald | None: about as common where it stands |

- It stays where it is when its own height has at least half as much of the ore as the best one. High on a mountain, iron
  is looked for up there. No height within four blocks of the top of the ground is named.
- It digs a shaft in stages of 24 blocks and then a tunnel, never through a block with water or lava beside it. After each
  stage it looks round, so ore that comes into view on the way is taken. What cooks for under a minute is waited for first. After the
  place below home it looks from places in a ring, as far apart as it can see, and last from the surface.
- It takes a pickaxe with 100 uses or more, and makes one first when it can. When the last one breaks on the way, it stops
  and makes another. A worn tool that the plan is replacing, or has other work for, does not dig the way.
- An ore and its deepslate form are one source.
- The way up is walked in stages too. What is broken out of a gap too low to stand in is dug out.

These heights are for the overworld. In other dimensions a body looks round where it is.

## Where some was seen before

What a look round shows is kept for the crew (`Sightings`): one record for each kind of block and each 16 blocks of the
world, 32 places a kind, saved with the world. Ore that is passed with an open face counts too; stone does not, it is everywhere.

- A body that sees none of what it needs goes to the nearest such place before it explores, and to an ore's own height only when it
  knows of none. It goes up to four times `explore_cap` from home (256 blocks by default, 0 with a cap of 0).
- Ore deep down is dug to as in the section above, with a pickaxe that lasts.
- Bodies of one job do not go to the same place. One is gone to once in a job; when nothing is left there it is forgotten.

## The chests at the base

The chests and barrels within 24 blocks of the base (6 up, 12 down) are one store (`DeliveryChest`).

- They fill one after the other, the nearest to the middle first. What does not fit goes into the next.
- A chest the crew knows to be full is not walked to. After a minute it is worth a look again, before a new one is made.
- When none has room the body makes a chest. It goes at the end of the row the others stand in, so that every front stays free. The first of
  all goes by the middle of the base.
- A base too far off to be seen is known from the crew's memory; when nobody knows of a chest there, the body goes home first.
- What was delivered is not taken back out, and what lies in the base already does not count as brought.
- A chest to make room with, when nothing is to be delivered, still goes down where the body works.

## How a job ends

It is done when the team holds the count and every body has settled. Anything it could not get is
reported with a reason: `no_source_in_view`, `no_reachable_source`, `no_animals_in_view`,
`animals_not_caught`, `low_health`, `inventory_full` or `no_delivery_chest`. A body that spends 1,200
ticks without useful work or a declared wait is reported as stalled and leaves the job.

`scripts/run-gather.py` runs a gather in the lab ([LAB_OPERATIONS.md](LAB_OPERATIONS.md)). On the play
server it is an order to a companion ([COMPANION.md](COMPANION.md)).

## Owner's decisions (December 2)

- Bodies work from one pool, finish the deposit they begin, and stop bulk at the count. Clay and sugar
  cane are bulk.
- With `finish_deposits` off, a tree that has been begun still comes down whole.
- Ore mined for a tool or another step follows the same rule: its vein is finished too.
- Large veins are finished, with no size cap, even when that brings home several hundred extra.
- Helping another body stays the pool's last piece of work, and `share_done` keeps its name.
- Ore passed on the way is taken by default (below).

## Helping

A body with nothing else to do is given help as its piece (`WorkPool.Kind.HELP`): half of the first thing another has
still to gather for its crafts, brought by way of a chest. It is the last thing offered: at the start to a body with no
share, later to one that comes free when no whole craft can be moved to it and at least 8 are still to be gathered. What
the team wants raw is everybody's already and takes no help. `HelpDesk` keeps what of it lies in which chest.

## Ore on the way

A body that comes by ore it is not looking for mines it, as a player would (`OreSeen`, `GrabOre`). `grab_ores` is on by
default; checks that measure only the wanted work turn it off.

- **What counts:** a vein with an open face, which the body can mine with a tool it holds, that no want and no step of
  its plan is after. Ore it went out for itself before is not taken this way later. Not logs, bulk or animals. Ore
  closed in by rock is not known of: a player does not see it either.
- **Where:** within 8 blocks sideways and 4 up or down of the body, looked at every 4 blocks it goes. A vein passed on a
  long walk is gone back to from at most 16 blocks. Off for ore, it measures both from where it left its own work:
  one vein does not lead it on to the next.
- **When:** before the body walks off to its next blocks, once all in reach is broken and picked up, and between two
  pieces of work. It takes the whole vein, then goes back; the deposit it works stays its own meanwhile. A vein is one
  body's. A starving body leaves it, and so does one whose teammates have nothing left to do but wait for
  the rest of the order.
- **Tools:** the lowest tool that will do. The vein is left when that tool has not the uses for it beside what the plan
  wears, or is one the plan spares.
- **Full pack:** what was dug through and is neither wanted nor kit is thrown away first. Ore is never thrown away for
  that, only for a want when nothing else is left to go.
- **Counting:** it does not count toward the order. It is kept, and delivered with the rest. The event is
  `job_ore_grabbed {body, deposit, item, count}`.

## Known limits

- Two and three bodies fell a grove 2 to 3% slower than before the pool; the cause is open.
- A side is measured in a straight line, so its owner may have a longer way round to it. A block one
  body cannot reach goes to the other side.
