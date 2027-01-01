# Best runs kept on Caine

The fastest finished run of each kind, kept whole (event log, map, checkpoints, timing) so
a new run can be compared with it and looked into. Cleaned up on January 1, 2027: every other
old build, gather and test run on Caine lost its raw logs and kept its small result files
(`digest.json`, `summary.json`, `build.json`, the final checkpoint).

`mclab prune` keeps every run that a document under `docs/` names, so **this list is what
protects these logs**. When a new run beats one, replace its line here; the next prune then
removes the old one's logs. Paths are under `results/companion/` unless the line says otherwise.
"Job" is the time the bots worked, "run" includes setting up and clearing the arena.

## Builds in survival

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

## Builds in creative

| Build | Bots | Time | Kept run |
|---|---:|---:|---|
| Mansion, 81,981 blocks (700 ground blocks were dirt for grass) | 10 | 14,148 ticks | `20261224T023350865162Z` |
| Large house | 10 | 683 ticks | `20261224T023255299155Z` |
| House of 1,225 blocks | 4 | 812 ticks | `20261230T131303322522Z` |
| Large house | 1 | 277.0 s | `20261223T162523437767Z` |
| Hoppers | 1 | 56.4 s | `20261223T155907610133Z` |
| Garden | 1 | 43.2 s | `20261223T181715592377Z` |
| Small house | 1 | 27.2 s | `20261223T140316497814Z` |

## Gathering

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

## Walks past mobs (November 7)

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
