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
   [migration/PLAN_2026-12-19.md](migration/PLAN_2026-12-19.md).
3. **Combat.** The mob ladder up to the bosses, one body and then several.

## Building

| Next | Issue |
|---|---|
| Large-house speed: on the 26.4 site three bots take 53 to 55% of the one-bot time (512 and 527 s against 966 s). The goal is a third, which needs three bots that together walk no further than one and never wait; they walk half as far again and wait an eighth of their time. The numbers and what was tried are in [DECISIONS.md](DECISIONS.md) (December 29). Open: whether to go on with this goal | [#58](https://github.com/marcmontecalvo/mcb/issues/58) |
| Single decisions of a build crew still take up to half a second in the simulator (up to eight zones, each with its stands and their sight lines). They no longer follow each other every tick ([IMPLEMENTED.md](IMPLEMENTED.md), December 29), so a tick is late now and then | |
| The 6x6 piston door hangs on the order one bot builds in: when it waited five ticks at tick 6,523 it later walled in `6 79 4`, and the job ended 6 blocks short. Seen in the simulator with a pause put in, and once with another order of the zones; a meal or a fight could do the same | |
| The last of the walls of a wide site goes slowly: thousands of roof blocks wait for a few dozen cells far apart, and bots cross the site for single ones, now and then two for the same. A body should leave a far cell to a teammate that is nearer to it | |
| A house on ground that ends within the site's room round it (an island) stops with `blocked`: no walk leads out of the room, so each body counts as shut in | |
| The last 15 of the mansion's 81,785 blocks are out of the crew's reach: three logs and four leaves inside tree crowns that closed round them, and a few cells between walls. They should go in before what closes them in | [#105](https://github.com/marcmontecalvo/mcb/issues/105) |
| Scaffolding under a floor should come down before the floor goes in. On the mansion some 180 stood in the crawl space at the end, and the crew went in through the floor for them and closed it again | [#105](https://github.com/marcmontecalvo/mcb/issues/105) |
| Two walks fail live on the mansion: a body pressed against a block on a slab ledge (`route_swept_geometry_unknown_or_unsafe`, `164 -47 141`), and one that bobs with `boxed_in` at `185 -38 137` | |
| Details wait until the whole structure stands. On a wide site a wing that is finished could have its details while the roof of the next goes up | |
| Several bots and a person on one build: Marc builds the large house with four bots in the game. The orders, the chat lines and the runs with a scripted meddler are done ([IMPLEMENTED.md](IMPLEMENTED.md), December 29) | [#78](https://github.com/marcmontecalvo/mcb/issues/78) |

**Next body-agenda slices** ([design](design/BODY_AGENDA_2026-12-18.md)): meals and pickups of the workers
as stops on the agenda. Before the structure-tail hand-off of materials, a thrown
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
   `dome-base-only.build.json`, 206,312 blocks, origin 14 below the top ground block, on ground at least 15 deep.
   `dome-base.build.json` still has the hill, for matching or for building it too.
5. Then what makes them come out as drawn: ~~container contents, signs, banners, books and pots~~, done December 23
   ([#106](https://github.com/marcmontecalvo/mcb/issues/106)); ~~portals, fire and candles
   ([#107](https://github.com/marcmontecalvo/mcb/issues/107)), grown plants and trees
   ([#108](https://github.com/marcmontecalvo/mcb/issues/108))~~, done December 23; ~~frames, stands, paintings and carts~~, done December 23
   ([#109](https://github.com/marcmontecalvo/mcb/issues/109)); ~~animals and golems~~, done December 29
   ([#110](https://github.com/marcmontecalvo/mcb/issues/110)).

What the animals left open: a body that has shut itself into a room without a door, all its glass used up, does not get out
(seen in the simulator, two bodies on a doorless glass house: `shut_in`, and the job waits); bees moved in their hive with silk touch; leading an
animal into a pen without a gate, by taking a fence out and putting it back. The dome's own animals have not been hatched live yet.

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

Bots build devices from tested drawings and try them ([REDSTONE.md](REDSTONE.md)): a clock, a dispenser, two doors, an item sorter, a sorting system, a sugar cane and a kelp farm, a smelter, a combination lock, a push-button door, an item elevator and piston doors from 3 x 3 to 8 x 8, one in the floor and a railgun so far,
in creative and in survival. The GameTest harness [#112](https://github.com/marcmontecalvo/mcb/issues/112) is done. In order:

- more farms than sugar cane and kelp ([#115](https://github.com/marcmontecalvo/mcb/issues/115), its first set is done);
- a schematic's machines are compared with the drawing, and bots tell what most of them are for and whether they do that
  ([REDSTONE.md](REDSTONE.md#what-a-machine-is-for), [#111](https://github.com/marcmontecalvo/mcb/issues/111)). Shulker boxes, potions, minecarts and mob farms are among them since December 29, and rails are laid as they are drawn. Farms with animals or villagers in them, spawners and all machines of the giant base in one go followed on December 30;
- the model of what powers what, as the others need it [#114](https://github.com/marcmontecalvo/mcb/issues/114).

A **world eater** digs a 1,000 by 1,000 hole down to bedrock ([REDSTONE.md](REDSTONE.md#the-world-eater)). It gets through an ordinary world with a sea in it as well,
and in the Nether it lays ancient debris bare for the bots to fetch ([how](REDSTONE.md#in-the-nether-for-ancient-debris)).
What is left: less done by command, above all the springs that are scooped out of lakes; a deck that goes down by itself; bots that put it up.

Bots also run what they built when asked ([#116](https://github.com/marcmontecalvo/mcb/issues/116), done): they switch, load and empty it. An idle bot empties a farm
near it by itself when the chest fills up, and finishes the delivery when something comes between.

## Navigation and movement

| Next | Issue |
|---|---|
| Chains of moves in a fight; needs the movement measurements in [MOVEMENT_MEASUREMENTS.md](MOVEMENT_MEASUREMENTS.md) | [#118](https://github.com/marcmontecalvo/mcb/issues/118) |
| Nether: build and light a portal when none is known, End portals, and gathering in another dimension by itself | |

One copy of the step motor: the mod's `StepMotor` uses Minecraft types, and `sim.motor` repeats its
rules in plain Java. Move it into `route` on pure types behind a port (`MotorScene`: block facts, line
of sight, falling blocks, items and best tool, pose), which the mod and the simulator both implement,
as `LeapMotor` was. Start from the simulator's classes, comparing each rule with the mod's, by kind of
step. The mod's motor tests move along and run on both, then the simulator's copy is deleted.

Not yet measured live since their fixes: route stops for `world_changed`, and swept stops at pond
edges after wading became a walk.

## Combat and arena

| Next | Issue |
|---|---|
| Bosses: Warden and Elder Guardian (the Wither and the Ender Dragon are done with one bot). Then every fight with two, four and eight bodies ([mob ladder](design/MOB_LADDER_2026-12-18.md)) | |
| Nether fights not run live yet: zombified piglins, hoglins, wither skeletons and several mobs at once; warped fungus against hoglins; piglins angered by gold ore or a chest | |
| Remaining combat abilities ([design](design/COMBAT_ABILITIES_2026-12-18.md)): the glide boost while chasing; a chain in an arena match against a person; getting round behind a shield that stays up, with no axe | [#118](https://github.com/marcmontecalvo/mcb/issues/118) |
| Enchantments not priced yet: Quick Charge and the other crossbow ones, Punch, Knockback, Infinity, Channeling, Thorns, Respiration, Aqua Affinity | |
| Two vindicators at once against a sword or axe in iron, and two skeletons at once against a lone spear | [#82](https://github.com/marcmontecalvo/mcb/issues/82) |
| Arena: a 2v2 with a person on each side, a look at the team skins in game | [#86](https://github.com/marcmontecalvo/mcb/issues/86) |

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
