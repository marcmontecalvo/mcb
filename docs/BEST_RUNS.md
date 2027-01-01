# Best runs kept on each computer

The fastest finished run of each kind, kept whole (event log, map, checkpoints, timing) so
a new run can be compared with it and looked into. First the runs on Caine (Marc's Windows PC),
then those on the [MacBook](#macbook). Cleaned up on January 1, 2027: every other
old build, gather and test run on Caine lost its raw logs and kept its small result files
(`digest.json`, `summary.json`, `build.json`, the final checkpoint).

`mclab prune` keeps every run that a document under `docs/` names, so **this list is what
protects these logs**. When a new run beats one, replace its line here; the next prune then
removes the old one's logs. Paths are under `results/companion/` unless the line says otherwise.
"Job" is the time the bots worked, "run" includes setting up and clearing the arena.

## Builds in survival (Caine)

| Build | Bots | Job | Run | Kept run |
|---|---:|---:|---:|---|
| Large house | 1 | 1,246.8 s | 1,291.3 s | `20261223T141321138731Z` |
| Large house | 2 | 708.8 s | 748.5 s | `20261219T062951034296Z` |
| Large house | 3 | 584.5 s | 627.2 s | `20261219T201049644880Z` |
| Large house, site only | 1 | 455.9 s | 513.8 s | `20261130T180011403542Z` |
| Large house, structure from a ready site | 1 | 720.8 s | 1,011.0 s | `20261201T125009827607Z` |
| Large house, details from a finished structure | 1 | 341.0 s | 397.4 s | `20261130T171408008074Z` |
| Small house | 1 | 73.7 s | 110.5 s | `20261212T040409078226Z` |
| Small house | 2 | 77.0 s | 107.1 s | `20261212T041406752839Z` |
| Small house | 3 | 60.1 s | 89.1 s | `20261212T041556850932Z` |
| Hoppers | 1 | 465.0 s | 527.1 s | `20261223T160114597300Z` |
| Storeroom, natural ground (97 of 99 blocks) | 2 | 191.3 s | 293.7 s | `20261223T165655570071Z` |
| Storeroom, flat ground, items given | 2 | 26.2 s | 32.4 s | `20261223T065938845612Z` |
| Garden, items given | 2 | 111.5 s | 123.4 s | `20261223T181813442177Z` |
| Gallery, items given | 2 | 22.8 s | 27.5 s | `20261223T074011403413Z` |
| Pool, items given | 1 | 29.7 s | 33.1 s | `20261223T050244425784Z` |
| Shut-in | 1 | 26.9 s | 51.4 s | `20261203T052252611592Z` |

## Builds in creative (Caine)

| Build | Bots | Time | Kept run |
|---|---:|---:|---|
| Mansion, 81,981 blocks (700 ground blocks were dirt for grass) | 10 | 14,148 ticks | `20261224T023350865162Z` |
| Large house | 10 | 683 ticks | `20261224T023255299155Z` |
| House of 1,225 blocks | 4 | 812 ticks | `20261230T131303322522Z` |
| Large house | 1 | 277.0 s | `20261223T162523437767Z` |
| Hoppers | 1 | 56.4 s | `20261223T155907610133Z` |
| Garden | 1 | 43.2 s | `20261223T181715592377Z` |
| Small house | 1 | 27.2 s | `20261223T140316497814Z` |

## Gathering (Caine)

| Task | Time | Kept run |
|---|---:|---|
| Iron (seed 42424242) | 185.9 s | `20261206T041716132305Z` |
| 3 raw iron (seed 42424242) | 255.1 s | `20261206T042028733385Z` |
| Stone pickaxe | 722 ticks | `20261203T035500215698Z` |
| Raw iron, 3 bots | 2,037 ticks | `20261203T035500215698Z` |
| Iron pickaxe | 5,717 ticks | `20261203T032509849433Z` |
| Raw iron, 2 bots | 2,981 ticks | `20261203T032509849433Z` |
| Raw iron without ore vision | 2,074 ticks | `20261203T032509849433Z` |
| Raw iron, 1 bot | 2,775 ticks | `20261229T163724915834Z` |
| 64 oak logs, 2 bots | 4,329 ticks | `20261229T164404263488Z` |
| Deliver to a chest | 2,204 ticks | `20261229T164404263488Z` |
| With a full inventory | 653 ticks | `20261229T164404263488Z` |
| Dirt on flat ground | 588 ticks | `20261229T172733909850Z` |
| With a worn pickaxe | 4,594 ticks | `20261229T172733909850Z` |
| Ripe field | 385 ticks | `20261229T161353180241Z` |
| Ore on the way | 309 ticks | `20261229T163509695587Z` |
| One vein, 2 bots | 460 ticks | `20261229T173758896826Z` |
| One vein, 3 bots | 363 ticks | `20261229T173758896826Z` |
| 21 ancient debris | 4,501 ticks | `20261230T134130678998Z` |
| 3 ancient debris | 1,292 ticks | `20261230T133915196272Z` |
| Farm chores (the only finished run) | | `20261225T220659577044Z` |

Four were faster once, but those logs were already gone before this cleanup: stone pickaxe
712 ticks, iron pickaxe 5,295, raw iron with one bot 1,868, full inventory 637.

## Walks past mobs (November 7) (Caine)

Under `results/natural/`, one event log per route.

| Route | Ticks | Kept run |
|---|---:|---|
| R1 | 1,069 | `20261107T072139097255Z` |
| R2 | 632 | `20261107T071110532226Z` |
| R4 | 875 | `20261107T072139097255Z` |
| R5 | 923 | `20261107T072139097255Z` |
| R6 | 528 | `20261107T072139097255Z` |
| R7 | 675 | `20261107T071110532226Z` |
| R10 | 1,190 | `20261107T071110532226Z` |

No run of R3, R8 or R9 finished.

# MacBook

Cleaned up on January 1, 2027. The runs lie in the checkout they were made in, under its `results/companion/`; the prune
of a checkout reads the docs of that same checkout, so a worktree needs this file before its runs are protected.
Other runs kept their small files and their record in `results/run-records/`. Logs of the live tower and base in survival
(checkout `tower`) are not listed: they stay until both builds are finished.

## Builds (MacBook)

| Build | Mode | Bots | Job | Kept run | Checkout |
|---|---|---:|---:|---|---|
| Tower, 337,464 blocks (5 aged copper blocks differ) | creative | 10 | 66,418 ticks (55 min) | `20261224T124533677014Z` | `~/repos/mcb` |
| Its second job, which waxed the lightning rods | creative | 10 | 4,950 ticks | `20261224T164708595138Z` | `~/repos/mcb` |
| Mansion | creative | 10 | 1,152.9 s | `20261223T190332544345Z` | `~/repos/mcb` |
| Large house | creative | 10 | 67.5 s | `20261223T170909352618Z` | `~/repos/mcb` |
| Large house | creative | 5 | 94.9 s | `20261223T171729477387Z` | `~/repos/mcb` |
| Large house | creative | 2 | 171.5 s | `20261223T172215235837Z` | `~/repos/mcb` |
| Large house, stopped and killed on the way | creative | 10 | 949 ticks | `20261224T003457564229Z` | `~/repos/mcb` |
| Large house | survival | 4 | 466.1 s | `20261229T220842125148Z` | `building` |
| Large house | survival | 3 | 511.5 s | `20261229T182715064941Z` | `building` |
| Large house | survival | 1 | 914.3 s | `20261231T020910821441Z` | `tower` |
| Large house, from shulker boxes | survival | 3 | 8,941 ticks | `20261230T025909667953Z` | `bigbuild` |
| Small house | creative | 1 | 40.5 s | `20261222T231732191155Z` | `creative` |
| Small house | survival | 3 | 59.8 s | `20261229T154253602558Z` | `building` |
| Small house | survival | 1 | 81.1 s | `20261229T154302961674Z` | `building` |
| Farmyard | creative | 3 | 23.5 s | `20261230T010305314161Z` | `animals` |
| Farmyard | creative | 1 | 50.3 s | `20261229T235810273218Z` | `animals` |
| Farmyard | survival | 3 | 284.9 s | `20261229T231458428293Z` | `animals` |
| Fitted room, 599 blocks | creative | 3 | 31.7 s | `20261223T173155527975Z` | `~/repos/mcb` |
| Fitted room, 599 blocks | creative | 2 | 44.4 s | `20261223T175151294308Z` | `~/repos/mcb` |
| Fitted room, 599 blocks | creative | 1 | 63.3 s | `20261223T175005498029Z` | `~/repos/mcb` |
| Fitted room, 597 blocks | creative | 3 | 28.8 s | `20261223T165923843647Z` | `~/repos/mcb` |
| Fitted room, 597 blocks | creative | 1 | 62.6 s | `20261223T165427491403Z` | `~/repos/mcb` |
| Two pillars | survival | 2 | 69.2 s | `20261229T154125012053Z` | `~/repos/mcb` |

**Machines and parts of builds placed by `live-build.py`**, known by their number of blocks

| Blocks | Bots | Ticks | Kept run | Checkout |
|---:|---:|---:|---|---|
| 0 | 12 | 3,185 | `20261225T225703372661Z` | `floordoor` |
| 14 | 2 | 41 | `20261229T190459225759Z` | `redstone` |
| 15 | 2 | 67 | `20261229T185951960896Z` | `redstone` |
| 77 | 2 | 204 | `20261229T190101568464Z` | `redstone` |
| 79 | 2 | 107 | `20261229T190204901392Z` | `redstone` |
| 80 | 2 | 107 | `20261229T185716623836Z` | `redstone` |
| 92 | 2 | 128 | `20261225T021453965900Z` | `redstone` |
| 100 | 1 | 397 | `20261229T204226547498Z` | `redstone` |
| 112 | 2 | 152 | `20261229T190710603114Z` | `redstone` |
| 113 | 2 | 160 | `20261229T185840683799Z` | `redstone` |
| 124 | 2 | 139 | `20261229T190312775828Z` | `redstone` |
| 125 | 2 | 144 | `20261229T185751971058Z` | `redstone` |
| 130 | 2 | 133 | `20261229T201442887835Z` | `redstone` |
| 280 | 6 | 1,205 | `20261225T230451412449Z` | `floordoor` |
| 965 | 4 | 2,294 | `20261225T013419620927Z` | `redstone` |
| 965 | 6 | 2,625 | `20261225T014551372518Z` | `redstone` |
| 3,304 | 4 | 2,697 | `20261225T013151495541Z` | `redstone` |
| 3,304 | 6 | 2,260 | `20261225T014343704394Z` | `redstone` |
| 4,814 | 8 | 4,901 | `20261225T223957359003Z` | `purpose` |
| 5,577 | 4 | 6,032 | `20261225T025151258227Z` | `redstone` |
| 5,577 | 8 | 4,627 | `20261225T150300865282Z` | `redstone2` |

5,577 blocks is the fuel machine: all blocks in, lit torches and the like differ. 0 blocks is digging the pit of the floor door.

## Redstone devices (MacBook)

Ticks until built. The 3x3 door in creative has two entries: 84 ticks may have started from a door that partly stood.

| Device | Mode | Blocks | Ticks | Kept run | Checkout |
|---|---|---:|---:|---|---|
| button_dispenser | creative | 18 | 41 | `20261224T192023757595Z` | `redstone` |
| button_dispenser | survival | 18 | 113 | `20261224T194821995838Z` | `redstone` |
| combination_lock | creative | 79 | 101 | `20261225T001833188094Z` | `redstone` |
| combination_lock | survival | 79 | 429 | `20261225T002229877803Z` | `redstone` |
| floor_door_6x14 | creative | 1,874 | 4,932 | `20261225T225956682393Z` | `floordoor` |
| iron_door | creative | 26 | 48 | `20261224T192830870166Z` | `redstone` |
| iron_door | survival | 26 | 196 | `20261224T194821995838Z` | `redstone` |
| item_elevator | creative | 43 | 81 | `20261225T143849721338Z` | `redstone2` |
| item_elevator | survival | 43 | 491 | `20261225T002229877803Z` | `redstone` |
| item_sorter | creative | 35 | 89 | `20261224T193503663967Z` | `redstone` |
| item_sorter | survival | 35 | 432 | `20261224T194821995838Z` | `redstone` |
| kelp_farm | creative | 73 | 149 | `20261224T224923408930Z` | `redstone` |
| kelp_farm | survival | 73 | 740 | `20261224T215222025173Z` | `redstone` |
| piston_door | creative | 51 | 70 | `20261224T193503663967Z` | `redstone` |
| piston_door | creative | 53 | 119 | `20261224T192830870166Z` | `redstone` |
| piston_door | survival | 51 | 602 | `20261224T194821995838Z` | `redstone` |
| piston_door_3x3 | creative | 156 | 84 | `20261225T170852593173Z` | `redstone2` |
| piston_door_3x3 | creative | 156 | 421 | `20261225T151638895877Z` | `redstone2` |
| piston_door_3x3 | survival | 156 | 2,214 | `20261225T160144215863Z` | `redstone2` |
| piston_door_5x5 | creative | 427 | 1,427 | `20261225T151744229792Z` | `redstone2` |
| piston_door_5x5 | survival | 427 | 8,577 | `20261226T004300974944Z` | `doors` |
| piston_door_6x6 | creative | 673 | 2,587 | `20261225T151911168276Z` | `redstone2` |
| piston_door_6x6 | survival | 673 | 28,116 | `20261225T225957318101Z` | `doors` |
| piston_door_8x8 | creative | 2,018 | 6,397 | `20261225T154827099180Z` | `redstone2` |
| piston_door_8x8 | creative | 2,020 | 6,094 | `20261225T155509530285Z` | `redstone2` |
| piston_door_8x8 | survival | 2,020 | 14,087 | `20261226T002953796308Z` | `doors` |
| push_button_door | creative | 67 | 140 | `20261225T143849721338Z` | `redstone2` |
| push_button_door | survival | 67 | 1,111 | `20261225T002229877803Z` | `redstone` |
| railgun | creative | 1,667 | 2,148 | `20261226T151305804961Z` | `railgun` |
| repeater_clock | creative | 24 | 96 | `20261224T192023757595Z` | `redstone` |
| smelter | creative | 10 | 31 | `20261225T001939368412Z` | `redstone` |
| smelter | survival | 10 | 308 | `20261225T002229877803Z` | `redstone` |
| sorting_system | creative | 88 | 116 | `20261224T200644633538Z` | `redstone` |
| sorting_system | survival | 88 | 914 | `20261224T200508425940Z` | `redstone` |
| sugar_cane_farm | creative | 80 | 107 | `20261224T224923408930Z` | `redstone` |
| sugar_cane_farm | survival | 80 | 1,225 | `20261224T203831694647Z` | `redstone` |

## Checks and gathering (MacBook)

| Check | Time | Kept run | Checkout |
|---|---:|---|---|
| deliver_chest, ore_on_the_way (2 cases) | 235.9 s | `20261229T231612442344Z` | `basechest` |
| door, iron_door_button (5 cases) | 12.5 s | `20261225T003836082179Z` | `redstone` |
| door, iron_door_lever (8 cases) | 41.1 s | `20261225T162601313240Z` | `redstone2` |
| flat_20, near_wide (33 cases) | 116.9 s | `20261225T162827713926Z` | `redstone2` |
| lunge far, lunge close (2 cases) | not recorded | `20261222T222941872208Z` | `abilities` |
| redstone_deep (1 case) | 541.8 s | `20261224T011558530948Z` | `ore-height` |
| the gun is loaded and stands, at nothing, shot 1 (6 cases) | 144.9 s | `20261226T152130214454Z` | `railgun` |
| the gun is loaded and stands, wall at 100, shot 1 (5 cases) | 114.2 s | `20261226T151005261542Z` | `railgun` |
| the near vein is mined, the far vein is remembered (7 cases) | 157.4 s | `20261229T232757409316Z` | `basechest` |
| the order is taken, the helper is on the same build (9 cases) | 72.8 s | `20261229T215005719390Z` | `building` |
| 2 ancient debris from the hole | 217 ticks | `20261230T170658593750Z` | `nether-eater` |
| 5 ancient debris | 5,569 ticks | `20261230T164023322453Z` | `nether-eater` |
| 8 ancient debris | 2,113 ticks | `20261230T164841992327Z` | `nether-eater` |
| 8 ancient debris from the hole | 4,842 ticks | `20261230T165134326904Z` | `nether-eater` |
| 10 ancient debris | 3,086 ticks | `20261230T164514405143Z` | `nether-eater` |
| 11 ancient debris | 4,543 ticks | `20261230T161852559997Z` | `nether-eater` |
| 11 ancient debris from the hole | 5,395 ticks | `20261230T165543952976Z` | `nether-eater` |

## Never finished, kept as the only record (MacBook)

- **Base without its hill, creative**, second round, one job after the other: `20261224T134250316982Z`, `20261224T154235485905Z`, `20261224T161930320831Z`, `20261224T165206991415Z` (`~/repos/mcb`).
- **Mansion, survival**, one build over many restarts, 81,770 of 81,785 blocks: `20261230T032517288957Z`, `20261230T040950893638Z`, `20261230T044348659577Z`, `20261230T044515138048Z`, `20261230T044650209087Z`, `20261230T050829613643Z`, `20261230T055901696879Z`, `20261230T064001791891Z`, `20261230T073437652578Z`, `20261230T080926476483Z`, `20261230T084707473314Z`, `20261230T090938941455Z`, `20261230T094044657996Z`, `20261230T095814913180Z`, `20261230T100220222130Z`, `20261230T100721487589Z`, `20261230T103433411342Z` (`bigbuild`).
- **Machine tests without a verdict** (`circuits.json`, 38 MB in all): 
  - `~/repos/mcb-wt/purpose`: `20261225T223849128192Z`, `20261225T224420069489Z`
  - `~/repos/mcb-wt/redstone`: `20261225T010437357301Z`, `20261225T010550108365Z`, `20261225T011502167535Z`, `20261225T012126536021Z`, `20261225T013408227204Z`, `20261225T013617077493Z`, `20261225T014539582346Z`, `20261225T014807182247Z`, `20261225T014906786398Z`, `20261225T014936791492Z`, `20261225T024044039187Z`, `20261225T024804765826Z`, `20261225T025654992857Z`, `20261225T030547033799Z`, `20261225T031448849872Z`
  - `~/repos/mcb/.claude/worktrees/redstone`: `20261229T185727807857Z`, `20261229T185800289352Z`, `20261229T185850117796Z`, `20261229T185956879139Z`, `20261229T190113293648Z`, `20261229T190211892093Z`, `20261229T190321391170Z`, `20261229T190502666371Z`, `20261229T190521423024Z`, `20261229T190719826665Z`, `20261229T190947766382Z`, `20261229T190951277171Z`, `20261229T190959883693Z`, `20261229T193135404805Z`, `20261229T195249144717Z`, `20261229T201350308212Z`, `20261229T201402296994Z`, `20261229T201410036522Z`, `20261229T201452410824Z`, `20261229T201858714482Z`, `20261229T202308435290Z`, `20261229T204255298926Z`, `20261229T204307441729Z`, `20261229T212422112058Z`, `20261229T221319544249Z`, `20261229T224332872768Z`, `20261229T225429411168Z`, `20261229T231236796624Z`
