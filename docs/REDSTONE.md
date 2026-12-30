# Redstone devices

Bots build redstone devices from drawings known to work, then try them: they throw the switch and look whether the device does what
it should. They do not invent circuits (DECISIONS "Redstone is tested in the real game"). Unit `mcb-core/redstone` ([API](../mcb-core/redstone/API.md)).

## The devices

| Device | What it does | GameTest | Built and tried live |
|---|---|---|---|
| `repeater_clock` | A lamp blinks while the lever is on | yes | creative and survival, December 24 |
| `button_dispenser` | One press of the button, one loaf of bread | yes | creative and survival, December 24 |
| `iron_door` | An iron door with a button on each side, which shuts itself | yes | creative and survival, December 24 |
| `piston_door` | A lever shuts and opens a doorway two by two | yes | creative and survival, December 24 |
| `item_sorter` | One item of your choice (`item`, iron ingots unless told otherwise) goes into one chest, everything else into another | yes | creative and survival, December 24 |
| `sorting_system` | Three items (`first`, `second`, `third`) each into their own chest, everything else into the last | yes | creative and survival, December 24 |
| `sugar_cane_farm` | Cuts its cane when it is grown and stores it in a chest | yes | survival, December 24 |
| `kelp_farm` | Cuts its kelp when it is grown; it floats up and runs into a chest | yes | survival, December 24 |
| `smelter` | Smelts what is in one chest with the coal of another, into a third | yes | creative and survival, December 25 |
| `combination_lock` | An iron door that opens when levers one and three are on and two and four off | yes | creative and survival, December 25 |
| `push_button_door` | A doorway two by two; each press of either button shuts or opens it, and it stays so | yes | creative and survival, December 25 |
| `item_elevator` | While its lever is on, brings what is in the chest below into the one on top | yes | creative and survival, December 25 |
| `piston_door_3x3` | A lever shuts and opens a doorway three by three | yes | creative and survival, December 25 |
| `piston_door_5x5` | The same five by five | yes | creative and survival, December 25 |
| `piston_door_6x6` | The same six by six | yes | creative and survival, December 25 |
| `piston_door_8x8` | The same eight by eight | yes | creative and survival, December 25 |
| `floor_door_6x14` | A hole in the floor six by fourteen; each press of the button above it or the one below shuts or opens it | yes | creative, December 25 |
| `railgun` | A button fires one block of TNT some 98 blocks a tick fast, level, through a barrel | yes | creative, December 26 |

## A drawing

One file per device, `mcb-core/redstone/src/main/resources/mcb/devices/<id>.json`:

- `key` and `layers`: the blocks, from the bottom layer up, each row from west to east and the rows from north to south. `.` is air, a space
  leaves what is there. **It is drawn switched off**, so that nothing runs while it is built.
- `parts`: the cells that have a name.
- `holds`: what is in a part's slots.
- `with`: the items it can be made for, and those it is drawn with; the drawing writes `$name` for them. Each has to stack to 64, since a
  sorter counts on how full its hopper is.
- `controls`: how it is run once it stands: its `switches` (any one of them does it), its `input`, its `outputs`, and `words` for on and off that
  fit it better (a door is `open`ed). `code` names the levers that are on when it is on, with the others off. `shows` names the part and property
  that tell whether it is on when the switch does not (a button that toggles). `fuel` is where what burns as long as coal is loaded.
- `trial`: the steps that show it works. A step uses a switch (`use`), fills a chest (`put`) or only watches, for so many `ticks`, and says what it expects of
  the parts: that a value `stays` (after `settle` ticks), `ends` as something, `turns` so many times and at what beat (`every`), or
  that an item `drops` near a part, or that a chest `holds` exactly these items at the end (`holds_least`: these at least).
  A `slow` step waits for something to grow and ends once it has. `shows` names the block's property; without it the block itself counts.

To add one: write the drawing, name it in `Devices`, and give it a test in `DeviceTests`. A device with no test fails the build.

## Piston doors

The big doors have no flying machines. `scripts/draw-piston-doors.py` draws them from common parts; change that, not the files. From the click until the
whole doorway is shut, and until it is clear, in the game (`DoorSpeed`, which fails when a door gets slower), and what one creative bot took to build it, and bots in survival, from chests
beside the site:

| Door | Shuts | Clears | Built in creative | Built in survival | Blocks |
|---|---|---|---|---|---|
| 3 x 3 | 6 ticks (0.3 s) | 4 ticks (0.2 s) | 21 s | 1 min 51 s, one bot | 156 |
| 5 x 5 | 11 (0.55 s) | 10 (0.5 s) | 71 s | 7 min 9 s, one bot | 427 |
| 6 x 6 | 13 (0.65 s) | 14 (0.7 s) | 129 s | 23 min 26 s, one bot | 673 |
| 8 x 8 | 25 (1.25 s) | 30 (1.5 s) | 305 s | 11 min 44 s, four bots | 2,020 |

In survival nearly every block of a big door needs scaffolding, so a bot brings a stack of it. The chests hold a few more of each item than the drawing takes (5 %, at least two):
a block that is taken out for another may fall where nobody gets to it. None of these doors needs a start pulse, as no piston is drawn out in them.

- **Pistons on pistons.** A block that ends `k` cells inside the doorway needs `k` strokes. A fixed piston moves a carriage with the next piston on it, and that one
  the blocks of the door, or a carriage of its own. An extended piston cannot be moved, so in shutting the outer one goes first and in opening the inner one.
- **Power where it arrives.** The power of a piston on a carriage is where the carriage brings it, and can be on before: shutting times itself. Opening needs a repeater
  of two ticks between strokes. A piston also hears what would power the cell over it. One that faces up would hear its power a stroke too
  early, so below the 6 x 6 that power comes on late.
- **Slime beside honey.** A carriage holds the door blocks by slime or honey at their side, and the first door block of a row is the other of the two, or it would
  drag the carriage. The next row has them the other way round, so no row takes another along. All that stands still beside them is obsidian.
- **Twelve blocks** is what a piston moves. For three strokes a second fixed piston pulls the carriage up again, by a stone in front of it all; the
  first one only pushes.
- **Dust that climbs on glass** carries power up at once and never down. That makes it a diode without a repeater's delay, which keeps the late power of the outer pistons away
  from the inner ones.
- **The 8 x 8** lies in two layers, rows 2, 3, 6 and 7 in front and the others behind, since each row needs one beside it for its machinery. Its fourth stroke is
  a fixed piston that pushes the first of the others. What pulls the carriage back is carried as well: it pulls once, is taken back a block, and gets a
  short pulse to pull again. Six of its 25 ticks are the way of the lever's signal to the far side; the near side waits for that, as dust of both sides meets in the middle.
- **Where it stands matters here, too.** Neighbours of dust hear of a change in an order that depends on the place in the world. The first 8 x 8 passed
  its test and jammed in 9 of 48 places: a piston was told that its own dust had gone out while the dust a row higher still burned, and nobody told it again. `DoorSpeed` uses
  every door twenty times in a row; for a new one, do that in some fifty places.
- The outer two columns on each side of the 5 x 5 and the 6 x 6 are the 3 x 3's left side. The middle ones are three blocks behind them, or the slime of one would stick to the other.

### The door in the floor

`floor_door_6x14` shuts in 14 ticks (0.7 s) and is clear in 14, from the click of either button. Six of them are the way of the signal, before the first piston moves.
It takes 22 x 25 blocks, ten layers from the button on the floor to the one on the ceiling below. One creative bot built its 1,874 blocks in 247 s, into a pit that was dug before. Its rows work three blocks from each long side:

- **The pistons all hold the load itself.** Three lie one over the other behind the slime (or honey) under a row, and it takes along those that have not had their
  stroke. So there is no carriage and nothing to pull one back, and in opening each stroke is one pull. With the first stroke that is ten blocks and two pistons: twelve, the most there is.
- **Each has power only where the one before brings it**, as in the upright doors, but the lowest goes last: under it nothing else comes by. The first one also has a second
  source, which holds it until the second is back.
- **Every row is the same**, slime and honey by turns, and all move in the same tick. Another length is another number in `floor()`, up to 14: that is how far the dust carries.
- **Flush but for the frame.** The door is level with the floor. While it is open its blocks lie three wide along both long sides, under iron trapdoors that stand three sixteenths over the
  floor; one walks over them without a jump. Hidden under a flat floor the door would have to rise a block at the end, and what lifts it is a block too heavy.
- **A press while the other button is still in does nothing.** A stone button stays in for 20 ticks, longer than the door moves, so nobody can turn it round halfway.

## The railgun

`railgun` is a cannon of dispensers, dust, repeaters and TNT. `scripts/draw-railgun.py` draws it, shooting east; turn it for the other sides. 40 x 39 x 13 blocks.

| | |
|---|---|
| Speed | 97.5 to 98.9 blocks a tick, some 1,950 metres a second, by 120 charges |
| Aim | 0.0008 blocks to the side for each block ahead on average, 0.0035 at most in 176 shots |
| From button to shot | 4.6 s, with ten lamps that count down |
| Again after | 115 ticks (5.75 s); the button does nothing before |
| Loaded with | 47 shots or 48, 7,728 TNT; a shot takes 121 |

- **One cell, one tick.** 120 dispensers round a shaft drop their TNT at the same moment. All of it comes to lie in one cell and goes off in the same tick, so the slug beside it takes the whole push.
- **It breaks nothing.** The charges lie on a chest that is full of water, and go off inside its cell. Water swallows a blast that starts in it.
- **The slug lies a little higher** than the charges, on a lightning rod, which hides hardly any of it from the blast and holds the water back. An end rod does not: water washes it away. The push also goes up a little; the
  ceiling of the barrel takes that away in the first tick, so it leaves level and does not rub along the floor.
- **In the middle by a piston.** TNT is 0.98 wide and lies a hundredth to one side or the other, which is four blocks in four hundred. The slug drops into a side pocket, and a piston shoves it into the barrel. That leaves it
  exactly in the middle.
- **A row of dispensers stays silent** if nothing tells them that their power is gone. A dispenser also hears power two blocks over it, but is told of changes only within two blocks of the dust. So each climb has
  a second one beside it that powers nothing and goes out a tick later, and one dispenser in 16 is left out.
- **The trigger is held while the lamps run.** Without that a second press at the wrong moment has the first shot throw the second charge up the shaft, where there is no water, and it could go off in the tower.
- **Empty.** The slug's dispenser has 48 blocks of TNT and the others 64. It must run out first: a slug with no charge goes off in the breech. Fill it up only together with the others.
- **The dial** is the repeater on the deck. Each click lets the slug fly two ticks longer before it goes off. What it hits first stops it, and it goes off there.
- **How far** depends on the server: past the part of the world that ticks a slug freezes. `simulation-distance=32` gives 512 blocks from the nearest player.
- **What is ours.** TNT pushed by TNT, water against damage and many charges in one cell are what TNT cannons have long been made of. The rest was worked out from the rules of the game and not taken from a build we know: the chest, the rod and the ceiling, the side pocket, the dust that goes out late, and the countdown that holds the trigger.

`RailgunShots` hammers on the button of 16 guns in 16 places, turned all four ways. `scripts/check-railgun.py` fires one that stands on a server at walls.

## The world eater

A machine that digs a perimeter: it flies back and forth over the ground, makes copies of its own TNT and drops them, until there is a hole down to bedrock.
It is not one of the devices bots build; commands put it up. `scripts/world-eater.py` holds the drawing. Its GameTests are `FlyingMachines`.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/dig-perimeter.py X0 Z0 500 500 --ticks 5000 --minutes 300   # the whole hole
    MCLAB_INSTANCE=<name> uv run --locked python scripts/world-eater.py X0 Z0 --length 96 --lanes 16 --height 90 [--wiper] [--clear]   # one deck
    MCLAB_INSTANCE=<name> uv run --locked python scripts/hole.py X0 Z0 X1 Z1      # what is left, layer by layer

The scripts talk to the server over RCON (`enable-rcon=true` with a password in the `server.properties` of an instance of its own), and need its chunks loaded (`/forceload`, 256 chunks a call).
**Never run them on a world somebody wants to keep.**

**A lane** is 24 blocks and two minecarts, six blocks wide with the gap to the next one. It has two sections of twelve blocks, the most a piston moves. Each has a sticky piston that faces the other
section and an observer behind it, and each observer goes off when its own section lands. So one pushes the other ahead and is then pulled after it: a block every ten ticks, either way. All lanes are machines of their
own and stay in step.

**How the TNT is copied** (read from the game's code, 26.3). A piston first notes down all it is going to move and then moves it. Whatever is blown up in between is still on the list, so it is moved as well.

- A detector rail with a minecart on it powers the slime block under it, and with that the TNT beside the slime. The rail lands last, still powered, and tells only its own neighbours. The TNT touches the slime but not the rail, and does not hear of it.
- With the next push a dead coral fan beside the TNT loses its hold and breaks. That tells the TNT, which goes off; the fan and the TNT are on the list and come along.
- The order of the list decides. The rail has to be first on it, in both directions, and the block behind the fan's hold has to move before the one behind the rail.
- The section that is pushed copies its TNT, the one that is pulled does not. So one works eastward and the other westward, and every pass drops one TNT for each block.
- A wall behind the rail stands a block and a half high to a minecart, so it holds the cart and is held by the slime at once. That is the block that makes twelve enough.

**Turning round.** Seven observers in a row wait at each end. The first looks down on where the rail arrives, and the seventh stands right in front of the machine's own observer. The row takes 14 ticks, until both
sections are at rest, and then sets off the piston that flies back. They stand one over the other, so a lane needs no room outside the hole.

**Smooth walls** (Marc's way). Before anything flies, a line one block wide is dug all the way round the outline, down to bedrock, and water falls down it. No blast gets through that water, so the wall behind
it stays as it is. TNT falls from three blocks inside the line on. Water, too, that runs in from outside falls down the line. The springs lie in the ground *behind* the line: a spring in the line itself runs into the hole
as well and floods it, while water that has come from the side only falls. Without the line the walls lose three to five blocks and get ragged.

- **It needs looking after.** Where the falling water meets lava from a cave, stone forms in the line. Water lands on that, runs into the hole, and from then on keeps itself up beside the fall even
  after the stone is gone. In the first big hole whole hills were left standing under it. So after every pass the script opens the line again (`mend`), puts stones into lava that runs close behind it, and takes all running
  water out of the hole at once if some has got in.

**Starting.** A stone in front of the western observer is taken away. The seventh observer goes there afterwards: put down while the machine rests, it sets it off twice, and the machine jams.

**Height.** TNT goes off after 80 ticks and falls some 70 blocks in that time. Resting TNT is thrown up by other TNT, ten blocks at most in 7,000. Flown 17 blocks over the ground two of 16 lanes were hit, so a deck
flies 25 over it. From there it digs some 45 blocks, and then it is taken away and put up again lower down.

**Water and lava.** TNT that lies in water breaks nothing, and a single spring floods the floor for dozens of blocks round it. The spring ends up on top of a pillar. A **wiper** goes along that layer: the same
engine with a bar of stone eight blocks wide, which the water has to give way to. Many fly at once, wherever the way to some water is clear. A spring that they cannot get at gets a stone, by command, as a player would do by hand.

- **A layer goes at once or not at all.** What is left of it would fill it up again, two springs side by side make a third. So wipers fly side by side over the whole width, as wide as it takes (two to eight rows), go
  over a lake from its top layer down, come from the west and from the east by turns, and narrower ones go round a rock. What a row of a layer has left after that, up to twelve springs, is scooped out by command, as with a bucket. Their stone to start from
  stands inside the line: in it, water sets them off twice.
- **They start on the bank.** The engine is a layer higher than the bar, so it stands on the bank, and only the bar is in the water, at the first place where all of it has room. By command goes what is in the engine's way, often only
  the block under its rear slime. A spring right behind the bar gets a block of crying obsidian, which the slime cannot drag along. The two halves of the bar move by turns, and with a spring behind them the whole layer fills up again (GameTest `wiperFromTheBank`; without those blocks it
  fails). For the same reason they cannot start in the middle of the water. A wiper goes only where it takes more springs than it costs blocks.
  - Until December 26 a place nine blocks long and as wide as the bar was emptied for each, **and the water in it went, too, which nobody counted**. In a simulation on five saved lakes that was 29 to 52 % of all springs.
  - The same simulation, old way and new: 963 to 4,528 blocks dug for a lake and not 14,965 to 42,695, no springs taken away with them, but two to four times as many scooped out and 1,800 to 14,000 blocks behind the bars. All in all 55 to 70 %
    less by command, with a fifth to three quarters more wipers. It is a rough one (four layers a deck, no running water).
  - **Dug that way** (December 26, instance `eaterless`, 98 by 98 each). At 64 200, the patch with 39,000 springs from above: 99.5 % gone, 138 of 48,400 wall blocks, but 140,150 ticks where the old way took 101,700. By command for the water:
    579 blocks dug, 2,635 behind bars, 10,498 springs scooped, 1,972 stones. At 200 200, a deep lake with 152,000 springs: 99.0 % gone, 163 of 39,400 wall blocks, 243,320 ticks; 1,251 dug, 9,239 behind bars, 25,663 scooped, 2,592 stones.
    What the old way took by command there in all is not known, because the places were not counted.
  - **They fly backwards, too.** Water that changes in front of a wiper before its start sets off its front observer, and it flies off the wrong way. Three got out a few blocks through the line at 64 200. A block of crying obsidian stands behind
    each since then (GameTest `wiperOnlyFliesForward`), and at 200 200 none got out.
- **`max_block_modifications`** has to be 1,000,000: over the limit a `fill` does nothing, old decks stay in the air and the next ones climb. The script sets it now.
- **Small pools**, up to 100 springs, get stones by command. In a lake stones only stop the wipers.
- **An ordinary world** (December 26, instance `eaterwet`, 98 by 98 from 336 200, `20261226T170913393767Z` and the runs after it): half of a lake 17 deep, 158,000 springs, and the buried pools under it. All of its water is gone, and of 953,000
  blocks 9,600 are left, most in the bedrock layers. The lake outside stands right behind the line of falling water, and of the 43,000 blocks of wall behind it the last three runs, the only ones that counted, lost 5. It took some 2,300 wipers, 915 stones and more than 800,000 ticks, eleven hours
  at the normal speed and about an hour here. That was with wipers that all started at the edge of the hole, where land round a pool stopped them, and without the scooping.
- **Faster.** The same patch again, from the same ground, with wipers that start beside the water (instance `eaterfast`, `20261226T181041870344Z`): 145,570 ticks, two hours at the normal speed and some eight minutes here, about a sixth of the
  ticks. 9,800 blocks were left. It took 2,645 wipers, 745 stones and 9,269 springs scooped out. A second patch, at 64 200 with 39,000 springs, took 101,700 ticks for 1.12 million blocks and left 4,600. Of the wall 169 blocks of 43,900 and 151 of
  48,400 went.
- **500 by 500 in an ordinary world** (December 26, instance `eaterfast`, the same 518 16 as the dry hole, `20261226T182719364883Z` to the last run before 14:46). Over half of it was sea, 2.6 million springs. 99.0 % of 26.75 million blocks are gone
  over the bedrock layers, and all but 394 springs. 730,000 ticks, ten hours at the normal speed, 78 minutes here. With the water out a pass took 3.6 to 4.3 layers, as on dry ground.
  - By command: the line round it (225,000 blocks), 79,000 wipers in batches with some 850,000 blocks dug for their places to start (3 % of the hole) and the springs in those places, which were not counted, 256,000 springs scooped out, 39,000 stones in small pools, some 34 decks put up.
  - The wall is whole: 6.4 % open right behind the line, 6.5 % four blocks further.
  - **What went wrong.** Over open water nothing stopped a wiper at the edge. Hundreds flew on through the line, drained stripes of the sea outside, some 40 blocks out on the east side, and stayed there. Since then a block of
    crying obsidian stands in their way at the edge; on a fresh lake patch none got out (296 424).
  - A ridge three blocks thick was left standing along the west wall, where TNT falls from half the lanes only, and kept the decks too high. What lies within twelve blocks of a wall does not count for that any more, and every
    fourth deck lies three rows on.
  - A deck shifted like that lost most of its lanes at first. Its TNT fell on blocks that hung right under it. Those are taken away now, 14 blocks down.
- **1,000 by 1,000 in an ordinary world** (December 26, instance `eaterless`, 1,004 by 1,004 from -6028 -1356, `20261226T212136216529Z` to the last run before 22:06). 115 million blocks and 3.85 million springs, with hills, frozen lakes and icebergs.
  99.2 % of the blocks are gone over the bedrock layers and all but a hundred springs. More than 1.35 million ticks, nineteen hours at the normal speed, five and three quarters here with fourteen changes to the script on the way.
  - The wall is whole: 9.1 % open right behind the line, 9.3 % fifteen blocks further. No machine was found outside. Left are mounds under the last lakes, a ridge along the west wall, one thin wall between two lanes, and lava.
  - By command: the line (451,000 blocks), over 217,000 wipers and 52 decks put up, 1.7 million springs scooped (the same ones often more than once, because lakes filled up again), 195,000 stones, 77,000 of them in the last five lakes, some 180,000 blocks of
    ice, and at least 183,000 blocks dug or set for wipers, 135,000 dug along the walls and 323,000 taken out of the way of the decks. The last three were not written down in nine of the fourteen runs.
  - **What the size brought out**, each of them fixed: a row 1,000 long nearly always holds another lake, so leftovers are scooped line by line and not only in rows with twelve or fewer; time stands still until they are out. Ice and icebergs stop
    wipers and TNT in the water round them does not break them, so they are taken out. Water a layer higher runs in front of the observers and jams a wiper, so the highest water goes first over the whole width, and a wiper is stopped right behind
    its own water.
  - **Slime beside slime.** A wiper that flies past another one takes hold of its slime, and both jam. Neighbours are of slime and honey by turns now, which do not stick to each other (GameTest `wiperGetsPastAnother`). Those of two or three rows have
    their pistons at the edge, which both stick to, so they wait when something would pass them.
  - **Each lane at its own height.** One mound used to keep the whole deck so high that its TNT went off in the air over the low ground. Now every lane flies as low as its own strip allows, and none flies over a strip that is done.
- Running water inside the hole is taken away by command after each pass (`mend`), and that helps a good deal. In the 500 by 500 hole that command still took springs along with it, some hundred at the most.
- A snowy biome does not help: water with water on all four sides does not freeze.
- The big hole was dug before all this, in a world whose buried lakes and sea are switched off by a data pack (`aquifers` taken out of the noise settings, `sea_level` -54). Hills, caves, springs and the lava below y -54 are as ever.

**Server settings** for the big runs: `block_drops false` (or every hole leaves millions of items), `random_tick_speed 0`, no mobs. Neither the machine nor the TNT needs them.

**What is new and what is not.** Copying TNT with a rail, a coral fan and slime, engines of two pistons and two observers, and flying decks of such lanes are common techniques. The layout was worked out from the game's
code, without a known build: copying both ways within twelve blocks, the wall that does two jobs, the seven observers that turn a lane, and the wiper. The line of water is Marc's.

**The 500 by 500 hole** (December 26, `20261226T160545207622Z`, `20261226T161429438681Z`, `20261226T162633848828Z` and the runs after them). 83 lanes, 1,992 blocks that fly, 166 minecarts and 1,162 observers that stand still.

| | |
|---|---|
| Ground | hills and caves, 46 to 83 high, 26.6 million blocks |
| Gone | 98.9 % of what lay over the bedrock layers (y -59 and up); the middle column is down at y -61, in the bedrock |
| Left | 304,000 blocks, most of them ramps along the north and south walls, some hanging in the air, and the lava below y -54 |
| Walls | as they were: right behind the line 8.6 % of the wall is open, five blocks behind it 8.9 %. That is the caves |
| Time | 259,000 ticks: 3 h 36 min at the normal 20 a second, 49 min of `/tick sprint`. Nearly half of the 50 passes got little done: the wet hills, and the ramps at the end |
| A pass | 4 to 5 layers over dry ground, one minute sprinted, about 12 ms a tick |
| By command | the line round it (224,000 blocks dug), about 1,070 stones in springs, and a new deck 31 times, mostly to go lower |
| Damage | most passes cost none to 15 of the 166 minecarts, when decks flew only 18 over the highest hills; a new deck brings them back |

**Why lanes stalled.** In seven of the 50 passes most of a deck stopped or fell out of step, mostly when water had got into the hole. Tried afterwards on a lane alone: water that runs past it tells its TNT, which is
powered and does not know it, and that sets it off. The section then has eleven blocks, can push a twelfth, and pushed the last observer of the turning place away. A block of crying obsidian stands behind that observer now, and a
lane without TNT flies on (GameTest `withoutTnt`). It drops nothing in one direction until a new deck goes up.

### In the Nether, for ancient debris

No TNT breaks ancient debris, so a hole down to the bedrock leaves all of it hanging in the air or standing on the floor, where a player sees it.

    MCLAB_INSTANCE=<name> uv run --locked python scripts/nether-site.py X0 Z0 --size 192 --long 48 --wide 50        # where to dig
    MCLAB_INSTANCE=<name> uv run --locked python scripts/dig-perimeter.py X Z 48 50 --nether --deck Y --ticks 1000   # it prints X, Z and Y
    MCLAB_INSTANCE=<name> uv run --locked python scripts/mine-debris.py <run folder of the dig> --bots 2             # bots get what was laid bare

- **The place.** The bedrock roof is in the way of a deck from above, so the first one flies in the open space of a cavern, 25 blocks over its ground, and the ceiling stays. `nether-site.py` goes by what can be seen there: little rock where the deck
  flies, little lava, and rock where debris lies (y 8 to 24). It does not look for the debris itself. What still stands in the deck's way, or so close under it that TNT would go off beside the machines, is dug by command and counted (`headroom`).
- **Lava in place of water.** Water dries up there, so lava falls down the line round the hole. It stops a blast just as well: 56 of 11,818 blocks of the wall went in the first hole and 98 of 10,049 in the second. The line ends eight blocks under the
  deck, because lava sets TNT blocks near it on fire. At the end its springs are stopped, what lava stands behind the line is walled off and the hole is drained (`dry_up`): what a bot mines burns in no stream then.
- **No lane flies lower than y 45.** TNT gets down to the floor from there, and the machines need no room among the layers where most debris lies. What hangs higher can still be in their way: every fourth deck needs 17 blocks
  under its lanes free. A lane then flies over such a piece, as long as its TNT still gets down to the ground from there. What cannot be flown over goes with the room that is dug by command, and `debris-in-the-way.json` says where it was;
  `debris_flown_over` in the end line counts what was saved.
- **Lava that no wiper gets at,** in the corners mostly, is bailed out at the end (`bailed`), as a player does with a bucket. TNT does nothing to the rock under it as long as it is there, so the dig goes on after that if nothing else was left to do.
- **Netherrack is soft.** One pass of 2,000 ticks took 36 layers off dry ground, where stone gives some four in 4,000.

| December 30, instance `nether-eater`, 26.4.1 | 48 by 50 at 8 8 (`20261230T131216116986Z`) | 48 by 50 at 16 64, 3,299 lava springs (`20261230T131826962808Z`) | 32 by 32 at 40 144 (`20261230T133523670010Z`) |
|---|---|---|---|
| Blocks before and after | 128,703, then 1,554 | 110,038, then 2,189 | 49,644, then 328 |
| Ticks | 8,360 | 15,060 | 18,260 |
| Decks, wipers | 4, 38 | 5, 148 | 4, 37 |
| Debris in the box, and laid bare | 9, 8 | 23, 21 | 5, 3 |
| Wall blocks broken | 56 of 11,818 | 98 of 10,049 | 95 of 5,609 |
| Brought in by two bots | 4 of 8, before the two changes below | 21 of 21 in 4,501 ticks (`20261230T134130678998Z`) | 3 of 3 in 1,292 ticks (`20261230T133915196272Z`) |

In those three holes, five of the 37 pieces hung in the way of the machines and were lost. With lanes that fly over them none was, in four holes on the MacBook the same day (same seed):

| 32 by 32 at 40 144, again (`20261230T160418694494Z`) | 32 by 32 at 328 184 (`20261230T160549790855Z`) | 32 by 32 at 112 352 (`20261230T160648503452Z`) | 48 by 50 at 320 136 (`20261230T162811301042Z`) |
|---|---|---|---|
| 5 of 5 laid bare; dug once more, two of them flown over (`20261230T163924058408Z`) | 11 of 11, one of them flown over | 8 of 8 | 10 of 10, and 1,371 lava springs bailed out |

Two bots emptied all four of them. `mine-debris.py` goes by the pieces of the hole that are gone and sends the bots again for what is left; what they brought in on Caine was counted by what they held, pieces from the walls included.

The first two bots went for debris in the rock outside the hole, which they knew through the wall, and lava still ran over the floor. Since then they go only for what has an open side (`seen_only`) and the hole is drained first. The second hole was drained
afterwards with `--resume` (`20261230T134046569457Z`). The bots are given diamond pickaxes, food and cobblestone and are put on the floor; they do not walk to the Nether, dig the line or build the machines.

## The same trial three times

| Where | What runs it | What it proves |
|---|---|---|
| Unit tests | `TrialTest`, `TryDeviceJobTest` | that a device that does not work is found out |
| GameTest | `DeviceTests` in `mcb-lab`, turned all four ways, in four places each | that the drawing works in the real game |
| Live | job `try_device`, by the bot that built it | that what the bot built works |

**Where a device stands matters.** In which order dust tells its neighbours that its power changed depends on its position. The first piston
door passed its GameTest and worked live, and in another run one side stayed shut: out of 30 rounds of 16 doors 24 had one that did. An upper
piston also reacts to the blocks beside the one over it, and when one of those lost its power last nothing told the piston. With glass there, 480 of
480 work. To judge a new drawing, run its test some thirty times over, not once.

`RedstoneBasics` tests the rules of the game that the devices count on. When a device fails after a game update, these tell whether the game changed.

    mcb-lab/gradlew -p mcb-lab runGametest [-Ptests=<name>]                      # seconds; part of the mcb-lab build
    MCLAB_INSTANCE=<name> uv run --locked python scripts/check-redstone.py --origin 0 -60 0 [--only iron_door] [--rotation 90] [--survival [--bots 4]] [--run]

The live check leaves what it built standing. With `--survival` the bot has iron tools and scaffolding, and a chest with the device's blocks. With `--run`
it then runs each device by its name.

## How the builders treat a circuit

The rules are `Dials` in `mcb-core/base`, for the creative and the survival builder:

- A repeater, comparator, note block, daylight detector or lever goes in as the game places it, and is used until it is as drawn.
- Levers are thrown when nothing else is left to do: a circuit that runs moves what is still being built.
- For the same reason what gives power by itself, a torch or a block of redstone, goes in after all other parts of its machine and after all
  that its pistons take along, and observers, which see every change, after that (`Machines`). Power and observers that a piston takes along come
  before the other power. What rests on power is not waited for, and where nothing else can be done the power goes in all the same.
  Then, too, it goes in by turns: what the pistons take along, then the power, then the observers. All at once, the machine runs before it is whole.
- A full hopper that holds a machine still, since a comparator reads it, is filled before the power goes in. Until December 30 it was filled last:
  the giant base's carpet maker ran while bots were still building it, and pushed its blocks apart.
- A machine may come to rest with a piston in that is drawn out, or keep running. What that piston has moved, slime and all, then stands one cell
  on and is right there (`Strokes`): "mending" it would put a block too many into the machine.
  A block that is in the way to another comes out all the same, and goes back.
- TNT goes in last of all, after the levers. Where power would set it off at once (`Power`) it is left out, and the build says so: `would_go_off` for that
  cell in creative, and in survival the build ends with `tnt_would_go_off`.
- What is walled in when all is built goes in with the walls: a hopper under a floor, with the chest it leads into, and water before the lid
  over it (survival; the creative builder digs its way in).
- What power decides (a lit lamp, a piston's arm, a locked repeater) is not the builder's business, and `try_device` looks at that afterwards.

## Rails

Nobody chooses how a rail lies. It joins the rails beside it that have an end free, and climbs only towards one that is a block higher. So it depends on the order in which they go down, and both builders keep to one (`Rails` in `mcb-core/base`):

- **The order is worked out before the first rail goes in.** `RailBed` has the game's rules, and `Rails` lays each group of rails in it in up to 80 orders until all lie as drawn. Two tracks side by side are laid one after the other, not criss-cross. A rail waits until those before it are in.
- **A slope with no rail at its upper end** gets one for a moment, as a player would do it: a rail goes up there, the slope is laid and turns up to it, and the rail comes out again. The slope stays. What is drawn there, a chest at the cart stops of the giant base, waits until then.
  That rail is the last one of the group, so a survival crew needs no more rails than are drawn. Only a slope that is alone takes one more.
- **At the end every rail is looked at.** One that lies wrong comes out with those laid after it, and they go in again, up to three times. `bent_rails` in the result names all that still lie another way. The build then fails: `rail_lies_wrong` for that cell in creative, and `rails_lie_wrong` in survival.
- **A rail that no order lays as drawn** (a bend with nothing to bend it) is laid all the same and named in `bent_rails`, and the build does not fail for it.
- `check_circuits` and `live-build.py --check` compare how a rail lies.

`RailTests` in `mcb-lab` lays 64 patches of random rails in the game and compares each rail with `RailBed` after every step. After a game update it tells whether the rules changed.

## The redstone of a schematic

A schematic shows its machines at one moment: which lamps were lit, which pistons out. Once a build has come to rest, `Circuits` compares
that with the world. Parts within two blocks of each other are one machine. Each machine then

- rests **as drawn**,
- **runs**: something in it keeps changing, and no part is missing,
- **differs**: a part is gone, or it rests in another state, or
- is **unseen**, since it was not loaded.

This tells whether a machine came out as it was drawn. Whether it does its work is another question ([below](#what-a-machine-is-for)).
A machine that differs may simply have been left in another position by something that happened while it was built.

- `job_start` with kind `check_circuits`: `{template, origin, rotation?, mirror?, ticks?, use?, prove?, slow?}`. Without `use` and `prove` it changes nothing. `circuits` has the counts and the
  machines that differ, with some of their cells.
- `try: true` on the build of a template does the same at its end; a build asked for by name does so always, and its result has `redstone`.
- `MCLAB_INSTANCE=<name> uv run --locked python scripts/check-circuits.py --build <file> --origin X Y Z [--at X Y Z] [--use --bots 4]`.

**Using it.** With `use: true` on `check_circuits` (`--use --bots 4` in the script) the bodies then go to every lever and button that belongs to a machine,
use it and see whether any other part of that machine changes within three seconds; a lever is put back. `switches` tells how many were used
and react, which are `dead`, and which nobody got to: nobody digs into the build. `for_looks` counts those that touch nothing that hears them, such as door
handles made of levers; nobody goes to those. Creative bodies fly there (`FlyThenUse`), through wooden doors, gates and
hatches, which they shut behind them; others walk. A switch that reacts does something, not necessarily the right thing. It is
only done when asked, since a machine may fire, flood or blow something up.

**Copper bulbs** turn with every pulse and stay so. The creative builder gives one that is drawn lit without power a pulse, with a block of redstone that it
puts beside it and takes away again, where that sets nothing else off.

**Sticky pistons that are drawn out** go in with their blocks where the drawing has them, one cell away, since they have no power yet. If they still have none at the
end, the creative builder gives each such a pulse, too, so that it gets hold of them (`Pulses`). Without it the fuel machine of the giant base never started.

**A survival crew** gives the same pulses (`PulseWork`) before it stores its leftovers, one after another: with a block of redstone when every body has a pickaxe
to take it out again, else with a redstone torch, which needs a whole block to stand on. The power stays until the bulb has turned or the piston is all the way
out. It uses what it carries or has in its chests and goes for nothing. `not_pulsed` in the result names what got none, and why: `no_power` (neither item is there),
`no_room` or `not_reached`.

**Locked repeaters** remember a signal, so what they show depends on what came first. Both builders (`Latches`) put one that is off in after its
lock has power, and the lock of one that is on last. At the end they take out what still remembers the wrong thing and put it in again.

## What a machine is for

`Purposes` (package `redstone.purpose`) reads what each machine of a drawing is for. It knows no drawings. It goes by what makes a machine what it is, and says `because` of what:

| `is` | What gives it away | How it is tried |
|---|---|---|
| `item sorter` | A hopper with one kind of item and place holders, read by a comparator, over another hopper | Five of an item go in; they have to come into its own chest, and the filter must not run empty. When nothing gets past the filter it is filled up, and has to open then. Of a hall, three lanes are tried |
| `smelter` | Hoppers that fill a furnace from above and empty it from below | Three raw iron, and a coal if there is no fuel. They have to come out as ingots, or at least burn and be passed on where the drawing does not show where to |
| `item maker` | Pistons that push carpets along beside slime. Hoppers full of them beside furnaces: they are fuel | The hopper that tells it to stop is emptied. It has to run until that is full, and then stop |
| `farm` with somebody in it | Drawn animals or villagers, or what is there for them: a dispenser with shears before grass, one that faces a hive, hens over a hopper, a field over hoppers with a villager or a composter, villagers or three beds near what kills golems | Only with `slow`. One looks who lives there, a creative bot lets in who is missing, and then somebody looks into the chest once a minute: for wool and eggs 10 to 11 minutes, for honey and a harvest a day, for iron a night and a day. Its levers are tried both ways |
| `farm` | A piston that cuts something that grows; a dispenser with bone meal | It has to store something, or leave it lying. What grows by itself is only waited for with `slow` |
| `door` | A switch, and an iron door or trapdoor, or pistons that move ordinary blocks | Each switch is used twice. A way has to open and shut, all of it, and go back |
| `lights` | Switches and lamps, and nothing else | Every lamp has to go on and off |
| `dispenser` | A switch and a full dispenser or dropper. A cannon is one, too: all its dispensers hold TNT | There has to be less in it afterwards |
| `item mover` | Nothing but hoppers and droppers from one chest to another, or under water | Four stones have to come out at the other end |
| `item mover` by minecart | A track over a hopper, with a chest or hopper cart on it or a hopper that loads one | Four stones have to come out of the chest at the other end. Where the hoppers under the track lead to no chest, such as to furnaces, the cart has to come back empty; one that does not leave gets a full load, since some wait for that |
| `box unloader` | A dispenser puts a shulker box down where a piston breaks it, over a hopper | A box with five stones goes in. The stones have to come into its chest, and the empty box into the chest for boxes |
| `box loader` | The same with hoppers that fill the box | 27 wooden shovels go in, one for each slot of a box. A full box has to come out: one that is broken too early is told with how many slots it had filled |
| `brewer` | Hoppers that fill a brewing stand from above and empty it from below | Three bottles of water, a nether wart if no other ingredient is in it, and a blaze powder. Three potions have to come out, and no water. Its levers are thrown first and put back before anybody looks, and its buttons are pressed once all is in |
| `mob farm` | A campfire over a hopper, lava in the way, or a shaft of 21 blocks, and a chest behind | A creative bot lets six mobs in from their eggs where the water begins, of the kind whose drops are in the chest, else zombies. Some of what they drop has to come into the chest. Without eggs, or where nobody gets in, it waits five minutes for those that come by themselves. With villagers near it the mobs are iron golems |
| `mob farm` with a spawner | The same with a spawner within ten blocks, or a spawner alone | Somebody stays within 12 blocks of it, since it makes nothing for those who are far away. Six of its mobs have to come within two minutes, one of a spawner alone, and some of what they drop has to come into the chest. If none comes, one is let in from an egg: if that one stays, it is too light there; if it vanishes, the world is peaceful |
| `unknown` | None of that. The words of a sign beside it are told, nothing is guessed | Not at all |

- **A doorway** is found by what opens, not in the drawing: where one gets from the cell before the wall to the cell behind it at one moment and not at the other (`Doorway`). A hole
  in the shut door, a row that does not come, and a door that does not go back all count as broken. What moves without opening a way leaves it `unsure`. When no lever does anything
  alone and there are up to five, all their settings are tried: that is how a combination lock gives its code away.
- **Three answers.** `works` is true, false, or null where nobody can tell, and `saw` says what was seen. Null is for what nobody gets to, what lacks something the drawing does not have (shears, a flower for the bees, the first
  sea pickle, moss under the bone meal), and what turned out to be something else.
- **The way there.** A bot looks at 20,000 cells round it, then goes by the rooms of the whole building, through doors as well (`Airways`). In the giant
  base, with 3.7 million cells of connected air, it gave up on six machines before. `unreachable` now means that there is no way: some lamps there are walled in.
- **A double chest** is opened by its other half where nobody gets at the one that is meant.
- **One trial does not spoil the next.** Those at the same place come one after the other, and smelters and movers come last: what they make goes on through the pipes
  for a while. A shulker box that something else got into is never full, so its loader is `unsure`.
- **Bees** stay in their hive at night and in the rain, so they are counted on a dry day. A machine that takes honey is `unsure` as long as no hive was full: nobody
  asked it for anything. A farm of one's own stands under glass, with a door: bees that find no flower at once fly off for good.
- **Bees next door** are not the farm's. Where other hives stand near, three bees are let in at one of the farm's own; where nobody can let any in, nobody can tell.
- **Two switches for one lamp** do not make either of them broken: a switch that changes nothing is tried once more with the others off.
- **A farm whose switch is drawn on** is tried with it off as well. The base's honey farm has such a switch, and stands still while it is on.
- **Afterwards** levers stand as they did, and what was put in is taken out of the chests again. What a filter or a hopper keeps stays there.
- `check_circuits` always has `purposes` with one entry for each thing a machine does, and so has a build of a template with `try: true`. With `prove: true` the bodies try them, one to a
  machine, and with `slow: true` they wait for plants: `scripts/check-circuits.py --prove [--slow] --bots 4`. Like `use` it is only done when asked. A companion that has built something says in `machines` what is in it.
- `PurposeTests` try all our devices without telling their names, twelve machines with a part missing, and pieces of the giant base and the tower (`scripts/cut-build.py` cuts them out). To teach a new kind: a rule in
  `Purposes`, a `Proof`, and a test with one that works and one that does not.
- **Our own machines for this** (`scripts/draw-machines.py` draws them): `box_emptier`, `box_filler`, `brewer`, `cart_line`, `mob_grinder`, `wool_farm`, `honey_farm`, `egg_farm`, `crop_field`, `iron_farm` and `spawner_farm`, each tried whole and with a part missing.
- **In survival** a bot tries a machine with what it carries, and says what it lacks: `scripts/check-circuits.py --prove --carry minecraft:cobblestone=16`. It has no eggs, so of a mob farm it waits for mobs that come.
- **The giant base's packing room** (`base_carts`) has two box loaders that work, and two tracks that feed 44 furnaces each. In the original drawing no cart leaves on either. Pasted into a GameTest with two rails put right, both run.
- **Two rails corrected in the base's drawing** (December 29), in `dome-base.build.json` and `dome-base-only.build.json`. The litematic is as it came, and a new conversion of it lacks the correction (`CORRECTED` in `tests/test_schematic.py` holds it):

  | Cell | Original | Now |
  |---|---|---|
  | 97 4 94 | `powered_rail` across the track, `east_west` | `north_south` |
  | 97 4 121 | `detector_rail`, flat, `north_south` | `ascending_north` |

- **Both sorters corrected** (December 30), in the same two files and held by the same `CORRECTED`:

  | Cell | Original | Now |
  |---|---|---|
  | 159 14 90 | `honeycomb_block`, which cuts the honey sorter's dust on its step down | `yellow_stained_glass` |
  | 159 13 90 | the dust under it, unconnected | runs up the step (`north=up`) |
  | 159 15 90 | a hopper held still by that powered honeycomb block, alone in its row | `enabled=true` |
  | 134 15 69 | nothing: the fletching tables' lane lacks its repeater | `repeater`, `facing=east` |
  | 134 14 69 | nothing | `grass_block` under the repeater, as in the other lanes |

  Bots built both machines cut out of the drawing and judged them: both sorters work.
- **Bots lay these tracks as they are drawn** ([below](#rails)). One rail of the base cannot be: 98 4 94 is drawn as a slope up to the other track, right beside the powered rail that was corrected. It lies flat, and the carts do not need it.
- **A spawner's mob** comes with the drawing (`spawns` in a build's `data`), and the creative builder gives it to the spawner with an egg when all else is done, so that nothing comes while it builds.
- **What an iron farm needs**, as the test yard showed: beds with two and a half blocks of air over them, or nobody sleeps, and only villagers that slept call golems; a full floor under them, since they do not walk about on glass;
  water of four blocks at most, or it is too shallow to push a golem; and a place for golems that is not right beside a wall, where they get stuck.
- **Not known yet:** farms that breed or cook animals, and how many mobs come to a farm by themselves. A cooker that throws eggs under lava did not work in the test yard: each egg knocks the chicks there up into the lava.

## Asking for one

- `job_start` with kind `creative_build` or `build` takes `device: <id>` in place of `template`, and
  `with: {item: "minecraft:gold_ingot"}` for a device that is made for an item.
- `/mcb build <id>` and the `build` tool take a device's id like a template's name. The bot takes what it carries or gathers, builds beside
  itself and then tries the device (`try: true` on a build job). The result has `works`, and in `untried` the steps it left out: those that
  need items it does not carry, and those that wait for something to grow. With any left out, `works` is null.
- `job_start` with kind `try_device`: `{device, with?, origin, rotation?, mirror?, slow?}`, the same as it was built with. It ends DONE, or FAILED
  `does_not_work` with what was seen instead.

## Running one

Bots write down each device they built, with its place, in `mcb-devices.json` beside the world, so that they know it by its name after a restart, too.
All bots share the book. A device that something else was built over is taken out, and so is one that a bot finds gone.

- `/mcb device <id> <on|off|open|shut|load|empty>`, or the `device` tool, which also takes an `item` and `count`, and for `empty` the place of a chest to
  put things into. The nearest device of that name is meant. If there is none, the answer lists those there are.
- `job_start` with kind `run_device`: `{device, do, items?: {item: count}, into?: [x, y, z], least?: percent}`; `empty` leaves a chest alone that is less than `least` full. With `origin` (and `rotation`, `mirror`, `with`), as it
  was built, it also runs a device that nobody wrote down.

| `do` | What the bot does |
|---|---|
| `on`, `off` | Sets a lock's levers to its code, or all off. Else uses the lever or button, unless it stands that way already, and looks whether that changed it. Where nothing shows that a button left it on, `off` is refused |
| `load` | Puts what it carries into the input, except food and what does not stack (tools, armor, buckets); a dispenser gets what it is made for, and a smelter's coal goes to the fuel. `items` says otherwise |
| `empty` | Takes everything, or only `items`, out of the output chests. With `into` it carries that there, in as many trips as it takes. Without, it stops when its bag is full and says what is left |

A creative bot flies to the device and stays clear of what moves in it. It loads what it carries as well: it takes nothing out of the creative inventory for this.

**Farms are emptied unasked** (`FarmChores`, run by the guard's `Handyman`). A survival bot that has had nothing to do for ten seconds looks after the farms in the book within 64 blocks:

- It opens the chest to see how full it is, the first time after five minutes. From then on it goes when the chest should be three quarters full at the pace
  it has seen, after 2 minutes at the soonest and 20 at the latest. One bot goes, and it walks back to where it stood.
- From three quarters of the slots on it empties the chest. It takes everything to the chest that somebody last had it emptied `into`, which the book keeps. If nobody ever said, it
  keeps what it takes, and goes only with 18 slots free.
- An order, a threat or a `stop` ends that at once; after a `stop` it takes on nothing for ten minutes. Once it has been idle for ten seconds again it takes what it still has of the harvest
  to the chest it was meant for (`do: deliver` in the event), and then goes on with the farm's chest. More than 64 blocks from there it keeps it until it is near again. A bot that died has dropped it, and a
  restart of the server forgets it: then it stays in the bag. It says what it took, and `chore` and `chore_end` events tell the rest.
- A farm is a device with an output that its trial waits for: the sugar cane and the kelp farm.

## Next

The order is Marc's (December 23): simple devices first, then doors, then sorting systems. The issues are in the [ROADMAP](ROADMAP.md#redstone).
