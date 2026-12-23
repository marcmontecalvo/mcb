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
   [migration/PLAN_2026-12-19.md](migration/PLAN_2026-12-19.md): one Java LLM client, then the
   talker, `llm_chat` and the coordinator.
3. **Combat.** The mob ladder up to the bosses, one body and then several.

## Building

| Next | Issue |
|---|---|
| Finish the build unit: scripted-human scenarios, the rest of the materials ledger, the three-body target (about a third of the one-body time, under half at worst) | [#71](https://github.com/marcmontecalvo/mcb/issues/71) |
| Large-house speed: compound drop pickups, fewer replans at water edges, direct hand-off between bodies and fuller chest visits. Best three-body run so far 666 s (11:06, Dec 19) against a target of 726 s, but runs on one commit spread widely, so it takes several samples | [#15](https://github.com/marcmontecalvo/mcb/issues/15) |
| Several bodies and a person on one build: disturbance runs, claims read out in chat, four bodies and a person, build orders for the captain | [#78](https://github.com/marcmontecalvo/mcb/issues/78), [#76](https://github.com/marcmontecalvo/mcb/issues/76) |
| Three bodies slower than expected on the benches | [#58](https://github.com/marcmontecalvo/mcb/issues/58) |
| A shut-in body's break-out gaps | [#67](https://github.com/marcmontecalvo/mcb/issues/67) |
| Dirt and cobble pillar towers have no building-level tests | [#96](https://github.com/marcmontecalvo/mcb/issues/96) |
| Record the small house again without staging | [#93](https://github.com/marcmontecalvo/mcb/issues/93) |
| A saved project record: site, materials left, progress, resume after a restart | [#80](https://github.com/marcmontecalvo/mcb/issues/80) |

**A protected cell inside a build's site blocks the whole job.** Decided, not built: go round one
in the margin, and stop before any work for one in the footprint (DECISIONS "Protected cells in a
build's site").

**Next body-agenda slices** ([design](design/BODY_AGENDA_2026-12-18.md)): meals, pickups, and the
guard as stops on the agenda. Until the guard is a stop it holds the agenda
(`JobHub.guardHolds`/`guardReleases`). Before the structure-tail hand-off of materials, a thrown
stack has to be identified by its thrower: `Handoffs` now hides every drop of the reserved item
within 12 blocks of the landing cell, a gather drop included.

### Big builds

The mansion (81,985 blocks), the survival base dome (844,297) and the tower (337,464) are converted
fixtures. No bot can finish them yet. The tower is 273 tall, so its origin goes at y 47 or lower.
In order:

1. ~~Water and lava sources, and waterlogged blocks~~: done December 23
   ([#102](https://github.com/marcmontecalvo/mcb/issues/102)), by bucket.
2. ~~Update the plan per changed cell instead of replanning on every placement~~: done December 22
   ([#103](https://github.com/marcmontecalvo/mcb/issues/103)), p95 tick on the mansion 44 ms.
3. A compact template for multi-million-cell boxes: [#104](https://github.com/marcmontecalvo/mcb/issues/104).
4. The runs, creative with one to five bodies and survival with the materials carried in: [#105](https://github.com/marcmontecalvo/mcb/issues/105).
   Open question for Marc: is the dome's terrain built block by block, or is the dome set on
   matching ground?
5. Then what makes them come out as drawn: ~~container contents, signs, banners, books and pots~~, done December 23
   ([#106](https://github.com/marcmontecalvo/mcb/issues/106)); portals, fire and candles
   [#107](https://github.com/marcmontecalvo/mcb/issues/107); grown blocks
   [#108](https://github.com/marcmontecalvo/mcb/issues/108); ~~frames, stands, paintings and carts~~, done December 23
   ([#109](https://github.com/marcmontecalvo/mcb/issues/109)); animals and golems
   [#110](https://github.com/marcmontecalvo/mcb/issues/110).

### Redstone

Bots place and use redstone blocks, but nothing knows how a signal moves. It is checked in the real
game through GameTest, not re-created in the simulator (DECISIONS "Redstone is tested in the real
game"). In order: the GameTest harness [#112](https://github.com/marcmontecalvo/mcb/issues/112);
a schematic's circuits built without setting them off, then checked
[#111](https://github.com/marcmontecalvo/mcb/issues/111); iron doors in navigation
[#113](https://github.com/marcmontecalvo/mcb/issues/113); the model of what powers what, as the
others need it [#114](https://github.com/marcmontecalvo/mcb/issues/114); tested designs on request
[#115](https://github.com/marcmontecalvo/mcb/issues/115); running machines
[#116](https://github.com/marcmontecalvo/mcb/issues/116).

## Gathering

| Next | Issue |
|---|---|
| Work pool steps 8, 8b and 9, and vein sharing by several bodies live | [#65](https://github.com/marcmontecalvo/mcb/issues/65) |
| Worn tools: barred tools in walk edits, replacement before the job is done, the left-over sum | [#66](https://github.com/marcmontecalvo/mcb/issues/66) |
| A starving body harvests crops (it already looks for game round home) | [#63](https://github.com/marcmontecalvo/mcb/issues/63) |
| Iron underground: the failing descent, mining at ore depth, legs that reach the ore | [#79](https://github.com/marcmontecalvo/mcb/issues/79) |

## Navigation and movement

| Next | Issue |
|---|---|
| Launches, 3-gaps and water clutches as route edges, then chains; needs the movement measurements in [MOVEMENT_MEASUREMENTS.md](MOVEMENT_MEASUREMENTS.md) | [#118](https://github.com/marcmontecalvo/mcb/issues/118) |
| Known open faults: a chain that once failed `no_spot` live and not offline, `hill_water` without an air check, a reach goal that ignores the caller's distance, two reach requests | [#90](https://github.com/marcmontecalvo/mcb/issues/90) |
| Follow course on a real server (the simulated one is done) | [#89](https://github.com/marcmontecalvo/mcb/issues/89) |
| Older planner, walk and report items, ported when touched | [#54](https://github.com/marcmontecalvo/mcb/issues/54) |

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
| Bosses: the Ender Dragon on the real End island, then Warden and Elder Guardian. Then every fight with two, four and eight bodies ([mob ladder](design/MOB_LADDER_2026-12-18.md)) | |
| Remaining combat abilities ([design](design/COMBAT_ABILITIES_2026-12-18.md)): the glide boost while chasing, wind jumps in routes | [#118](https://github.com/marcmontecalvo/mcb/issues/118) |
| Enchantments not priced yet: Quick Charge and the other crossbow ones, Punch, Knockback, Infinity, Channeling, Thorns, Respiration, Aqua Affinity | |
| Night and shelter: the ordered attack check, the raid ladder up to a full wave, a guard job, beds | [#82](https://github.com/marcmontecalvo/mcb/issues/82) |
| Arena live checks: PvP series, two bodies in PvE, 2v2, team skins | [#86](https://github.com/marcmontecalvo/mcb/issues/86) |
| Several bodies live, and signed skins | [#87](https://github.com/marcmontecalvo/mcb/issues/87) |
| Team coordination measured again now that the squad runs in the mod: raid ladder and 2v2 against `--solo` | [#88](https://github.com/marcmontecalvo/mcb/issues/88) |

Backlog: the arena's team coordinator has no model to talk to, since its model gateway refuses
connections ([#126](https://github.com/marcmontecalvo/mcb/issues/126)). Bots fight without it.

Raid work beyond that (fight preemption, the medic, `spread` as the swarm default) is parked until a
fight needs it. Later: a kite for a lone spear against a group, the bow after a spear charge, and
reading the dragon's perch so it can be hit in melee.

## Companion and chat

| Next | Issue |
|---|---|
| Live checks with a player in the world (follow, "come here", recovery after `/kill`, stop with the model unreachable); wire `/mcb goto` | [#81](https://github.com/marcmontecalvo/mcb/issues/81) |
| Delete what is left of the Python once each Java unit is qualified live | [#77](https://github.com/marcmontecalvo/mcb/issues/77), [#75](https://github.com/marcmontecalvo/mcb/issues/75) |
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
