# MCB roadmap

What is next, by subject. Each item links the GitHub issue that holds its details and
history; an item without one is described here in full. What already works, and how far it has
been proven, is in [STATUS.md](STATUS.md). Why things are the way they are is in
[DECISIONS.md](DECISIONS.md).

Issues live at `https://github.com/marcmontecalvo/mcb/issues/<number>`.

## Order

1. **The bot itself before the tooling.** Building, gathering, walking and fighting come before
   lab comparison features.
2. **Java port.** Logic moves into the mod when it is touched, and the Python copy goes in the
   same change. What is left, in order, is in
   [migration/PLAN_2026-12-19.md](migration/PLAN_2026-12-19.md): the team
   coordinator and its `llm_chat` ([#126](https://github.com/marcmontecalvo/mcb/issues/126)), on the Java model client chat has.
3. **Combat.** The mob ladder up to the bosses, one body and then several.

## Building

| Next | Issue |
|---|---|
| Large-house speed: three bodies take about 44% of the one-body time (613 s against 1,402 s, best 584 s), and the goal is a third. Most of it is walking between stands. Ideas: compound drop pickups, fewer replans at water edges, direct hand-off between bodies and fuller chest visits. Runs vary widely, so it takes several samples | [#58](https://github.com/marcmontecalvo/mcb/issues/58) |
| Several bodies and a person on one build: scripted-human and disturbance runs, claims and progress told in chat, four bodies and a person, build orders for the captain | [#78](https://github.com/marcmontecalvo/mcb/issues/78) |
| A shut-in body's break-out gaps | [#67](https://github.com/marcmontecalvo/mcb/issues/67) |
| Dirt and cobble pillar towers have no building-level tests | [#96](https://github.com/marcmontecalvo/mcb/issues/96) |
| A base chest cluster with capacity, and a table of resource sightings | [#80](https://github.com/marcmontecalvo/mcb/issues/80) |

**Next body-agenda slices** ([design](design/BODY_AGENDA_2026-12-18.md)): meals, pickups, and the
guard as stops on the agenda. Until the guard is a stop it holds the agenda
(`JobHub.guardHolds`/`guardReleases`). Before the structure-tail hand-off of materials, a thrown
stack has to be identified by its thrower: `Handoffs` now hides every drop of the reserved item
within 12 blocks of the landing cell, a gather drop included.

### Big builds

The mansion (81,985 blocks), the survival base dome (844,297) and the tower (337,464) are converted
fixtures. The mansion is built live in creative (December 23). The tower and the dome without its hill are built live too (December 23 and 24, [numbers](CREATIVE_BUILDING.md#proven-live)). The tower is 273 tall, so its origin goes at y 47 or lower.
In order:

1. ~~Water and lava sources, and waterlogged blocks~~: done December 23
   ([#102](https://github.com/marcmontecalvo/mcb/issues/102)), by bucket.
2. ~~Update the plan per changed cell instead of replanning on every placement~~: done December 22
   ([#103](https://github.com/marcmontecalvo/mcb/issues/103)), p95 tick on the mansion 44 ms.
3. ~~A compact template for multi-million-cell boxes~~: done December 23
   ([#104](https://github.com/marcmontecalvo/mcb/issues/104)). All three start a job in 512 MB.
4. The runs, creative with up to ten bodies (the mansion is done: ten bodies, 19:13, every block right) and survival with the materials carried in: [#105](https://github.com/marcmontecalvo/mcb/issues/105).
   The dome is built without its hill (Marc, December 23: the base is the goal, plain terrain is not worth the time):
   `dome-base-only.build.json`, 206,310 blocks, origin 14 below the top ground block, on ground at least 15 deep.
   `dome-base.build.json` still has the hill, for matching or for building it too.
5. Then what makes them come out as drawn: ~~container contents, signs, banners, books and pots~~, done December 23
   ([#106](https://github.com/marcmontecalvo/mcb/issues/106)); ~~portals, fire and candles
   ([#107](https://github.com/marcmontecalvo/mcb/issues/107)), grown plants and trees
   ([#108](https://github.com/marcmontecalvo/mcb/issues/108))~~, done December 23; ~~frames, stands, paintings and carts~~, done December 23
   ([#109](https://github.com/marcmontecalvo/mcb/issues/109)); animals and golems
   [#110](https://github.com/marcmontecalvo/mcb/issues/110).

What the live dome left open:

- **An armor stand that has shifted gets a second one.** Stands stood a quarter block off their cell's middle; four too many were put up over
  five passes, and one fell to where two bricks belong. Find what shifts them, and count a stand that is near its place.
- **A lever that starts a water machine** let water run over about 100 blocks of concrete powder for a minute, until the other levers were set. The
  retry at the end put them back.
  On December 24 it was a piston that pushed an observer off its cell each time the crew put that back; the crew now leaves it after two.
- **Three dirt blocks with air under them** (plan cells 236,13,125, 236,13,126 and 228,14,85 of the dome) do not stay: the body hovers beside them and gives up,
  and no placement of them is in the logs. In the simulator every one stands.
- **Generated structures.** The flat worlds of `builds` and `base` were made with `generate-structures=true`: a trial chamber lies where the dome's
  cellar goes, and ground the plan leaves out is missing there. Set it to false before the next world is made.
- **Two shafts side by side**: a body plans its way through another's open shaft, the other closes it, and the first gives its cells up as
  `unreachable`. One in twelve runs of the jungle tree with two bodies (`-Dbench.box=128,49,44,160,95,72`), and one full simulator run (206,168 of 206,169).
- **Hanging blocks in the simulator** fall only when a creative body takes their support. In survival `TendSimTest.cropsGrowWithBoneMeal` fails
  with it: plants fall when the soil is worked.

### Redstone

- **Containers inside walls** are put in, but filled last with the others, when nobody can open them any more. None of our drawings has one.
- **The survival builder gives no pulses**: a copper bulb that is drawn lit without power stays dark, and a sticky piston that is drawn out does not get hold of its blocks. The creative one does.

Bots build devices from tested drawings and try them ([REDSTONE.md](REDSTONE.md)): a clock, a dispenser, two doors, an item sorter, a sorting system, a sugar cane and a kelp farm, a smelter, a combination lock, a push-button door, an item elevator and piston doors from 3 x 3 to 8 x 8 so far,
in creative and in survival. The GameTest harness [#112](https://github.com/marcmontecalvo/mcb/issues/112) is done. In order:

- more farms: kelp first [#115](https://github.com/marcmontecalvo/mcb/issues/115);
- a schematic's circuits are compared with the drawing when a build is done, and bots use its switches when asked. What is left: whether a machine does
  the right thing when it is used, which no drawing says [#111](https://github.com/marcmontecalvo/mcb/issues/111);
- trapdoors in navigation [#113](https://github.com/marcmontecalvo/mcb/issues/113): a walk gets through no hatch over a ladder, wooden ones included. The planner knows no rung in an open trapdoor
  above a ladder, so there is no way up, and going down the motor stops on the hatch (simulator, December 25). Once wooden ones work, iron ones need only `DoorSwitches`;
- the model of what powers what, as the others need it [#114](https://github.com/marcmontecalvo/mcb/issues/114).

Bots also run what they built when asked ([#116](https://github.com/marcmontecalvo/mcb/issues/116), done): they switch, load and empty it. None does so by
itself yet, such as emptying a farm when its chest fills up.

## Gathering

| Next | Issue |
|---|---|
| Work pool steps 8, 8b and 9, and vein sharing by several bodies live | [#65](https://github.com/marcmontecalvo/mcb/issues/65) |
| Worn tools: barred tools in walk edits, replacement before the job is done, the left-over sum | [#66](https://github.com/marcmontecalvo/mcb/issues/66) |
| A starving body harvests crops (it already looks for game round home) | [#63](https://github.com/marcmontecalvo/mcb/issues/63) |
| Dirt taken from open sides instead of pitting flat ground | [#65](https://github.com/marcmontecalvo/mcb/issues/65) |

## Navigation and movement

| Next | Issue |
|---|---|
| Launches, 3-gaps and water clutches as route edges, then chains; needs the movement measurements in [MOVEMENT_MEASUREMENTS.md](MOVEMENT_MEASUREMENTS.md) | [#118](https://github.com/marcmontecalvo/mcb/issues/118) |
| Known open faults: a chain that once failed `no_spot` live and not offline, `hill_water` without an air check, a reach goal that ignores the caller's distance, two reach requests | [#90](https://github.com/marcmontecalvo/mcb/issues/90) |
| Older planner, walk and report items, ported when touched | [#90](https://github.com/marcmontecalvo/mcb/issues/90) |

One copy of the step and gap motors: the mod's `StepMotor` and `GapMotor` use Minecraft types, and
`sim.motor` repeats their rules in plain Java. Move them into `route` on pure types behind a port
(`MotorScene`: block facts, line of sight, falling blocks, items and best tool, pose), which the mod
and the simulator both implement. Start from the simulator's classes, comparing each rule with the
mod's; `GapMotor` first, then `StepMotor` by kind of step. The mod's motor tests move along and run on
both, then the simulator's copy is deleted.

Not yet measured live since their fixes: route stops for `world_changed`, and swept stops at pond
edges after wading became a walk.

## Combat and arena

| Next | Issue |
|---|---|
| Bosses: Warden and Elder Guardian (the Wither and the Ender Dragon are done with one bot). Then every fight with two, four and eight bodies ([mob ladder](design/MOB_LADDER_2026-12-18.md)) | |
| Remaining combat abilities ([design](design/COMBAT_ABILITIES_2026-12-18.md)): the glide boost while chasing, wind jumps in routes | [#118](https://github.com/marcmontecalvo/mcb/issues/118) |
| Enchantments not priced yet: Quick Charge and the other crossbow ones, Punch, Knockback, Infinity, Channeling, Thorns, Respiration, Aqua Affinity | |
| Night and shelter: the ordered attack check, the raid ladder up to a full wave | [#82](https://github.com/marcmontecalvo/mcb/issues/82) |
| Arena: a 2v2 with a person on each side, a look at the team skins in game | [#86](https://github.com/marcmontecalvo/mcb/issues/86) |

Backlog: the arena's team coordinator has no model to talk to, since its model gateway refuses
connections ([#126](https://github.com/marcmontecalvo/mcb/issues/126)). Bots fight without it.

Later: a kite for a lone spear against a group, and the bow after a spear charge.

## Companion and chat

| Next | Issue |
|---|---|
| Live checks with a player in the world (follow, "come here", recovery after `/kill`, stop with the model unreachable), and the longer follow course on a real server | [#81](https://github.com/marcmontecalvo/mcb/issues/81) |
| Voice from the web page | [#85](https://github.com/marcmontecalvo/mcb/issues/85), later |

Later: long projects over several sessions, picking up dropped items after a death, and a table of
facts about the world that every bot can read.

## Lab

| Next | Issue |
|---|---|
| The live panel for the lab and play servers, terrain on the map, "Use my position" on the build form; then `/legacy` can go | [#83](https://github.com/marcmontecalvo/mcb/issues/83) |
| Durable run comparison | [#84](https://github.com/marcmontecalvo/mcb/issues/84), deferred |
| The rest of the docs clean-up | [#97](https://github.com/marcmontecalvo/mcb/issues/97) |

## Delivery rules

1. Source and configuration hashes go with every live claim. A UI, a mock or an offline test does
   not qualify Minecraft behaviour.
2. Failed attempts are kept, and runs of different tasks or configurations are never added
   together.
3. When something is finished: close or update its issue, update [STATUS.md](STATUS.md) and the
   subject's own doc, and take the item off this page.
4. `Minecraft_AI_Technical_Handoff.md` (the original specification) is not edited.
