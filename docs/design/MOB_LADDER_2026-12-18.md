# The mob ladder: every mob, 1v1 to 8v1 (2026-12-18)

Status: design. L0 (the trial harness, section 5) is built and not yet run live (Dec 18); nothing else here is built. It sits alongside `docs/design/COMBAT_ABILITIES_2026-12-18.md` (the
**abilities doc**, slices A0–A11; A0 and A1 are done, A2 mace smash is being built). That doc adds *techniques*;
this one adds *opponents*. It covers the order we fight every mob in, the crews, ordered boss fights, and the
trial harness that measures them. Ladder slices are named **L0–L12** so they can't be mixed up with the A slices.

Marc's goal (Dec 18): work through every mob from creepers to the Warden, one bot against one mob and then 2, 4 and
8 against one. See whether we can beat everything and how fast. Tactics serve PvE and PvP, and chained moves
(abilities doc §3.9) are where it ends up.

Standing rules this design keeps: abilities are always on (a technique is priced, never toggled); realistic play
(only what a player with those items would do, the operator may `/give`, a trial may stage the scene); Java for bot
logic (Python only for the lab harness); fail fast with a reason (a cell or fight that fails twice the same way
ends with that reason, and no retry cap ever strands the planner); root cause, not safeguards.

## 1. Ground truth added for this ladder (26.3, javap, Dec 18)

Read from `minecraft-merged-deobf-26.3.jar` (bytecode constants and data tags). `D:\mcb\runtime` has no decompiled
sources. L0 moves these facts into `docs/COMBAT_MECHANICS_26.3.md` as §14.

| Fact | Value | Where |
|---|---|---|
| Ghast fireball deflect | A player's `attack` on any `#redirectable_projectile` (`fireball`, `wind_charge`, `breeze_wind_charge`) calls `Projectile.deflect(AIM_DEFLECT, …)`, which sends it along the attacker's look. A reflected fireball that hits a ghast deals **1000** (`Ghast.isReflectedFireball`, needs a Player attacker). A direct hit does 6, plus an explosion of power 1. | `Player.attack`, tag `redirectable_projectile`, `Ghast`, `LargeFireball` |
| Ghast | 10 health, follow range 100 | `Ghast.createAttributes` |
| Breeze | 30 health; in `#deflects_projectiles` (arrows and tridents bounce off) | tag `deflects_projectiles`, `Breeze` |
| Warden | 500 health, melee 30, knockback resistance 1.0, follow 24. After 200 ticks without landing a melee hit it uses the sonic boom. Darkness pulses every 120 ticks, radius 20, lasting 260 ticks. Anger: 35 default, +10 per projectile (within 30 blocks), +20 when hurt. | `Warden` constants |
| Sonic boom | 10 damage. Reaches 15 across and 20 vertically. 40-tick cooldown, charge-up about 60 ticks (sound at 34). Knockback 2.5 across and 0.5 up. **Goes through shields, armor and Protection**: `sonic_boom` is in `#bypasses_armor` (which `#bypasses_shield` includes) and in `#bypasses_enchantments`. | `SonicBoom`, damage-type tags |
| Wither | 300 health, armor 4, follow 40. Invulnerable for 220 ticks after it is built, then an explosion of power 7 at itself. `isPowered()` = health / max ≤ ½; while powered, **arrows and wind charges do nothing**. | `WitherBoss` |
| Ender dragon | 200 health. Once it has taken 25% of max health while perched, it takes off again. Damage to body parts is reduced (the 4.0 divisor, head vs body, read as a constant but the split is not traced). A crystal's destruction is passed to the phase. | `EnderDragon` |
| Elder guardian | 80 health, melee 8. Mining Fatigue **III** (amplifier 2) every 1200 ticks to players within 50, lasting 6000 | `ElderGuardian` |
| Guardian | 30 health, melee 6 | `Guardian` |
| Shulker | 30 health | `Shulker` |
| Ravager | 100 health, bite 12, knockback resistance 0.75 | `Ravager` |
| Creaking | 1 health, attack 3 every 40 ticks. While tied to a creaking heart (`isHeartBound`) it can't be killed; it stops moving while it is watched (`canMove`) | `Creaking` |
| Enderman | `isSensitiveToWater` (water hurts it); an `#is_projectile` hit makes it teleport; it reacts to thrown potions | `Enderman` |
| Piglin neutrality | Any piece of `#piglin_safe_armor` (gold helmet, chestplate, leggings or boots) | item tag |
| Hoglin fear | `#hoglin_repellents`: warped fungus (also potted), nether portal, respawn anchor | block tag |
| New 26.x mobs | `parched` (a skeleton variant), `sulfur_cube` (a cube mob: splits in 2, max size 2; its `sulfur_cube_hot` damage goes through shields), `camel_husk`, `zombie_nautilus` (undead mounts) | `monster/skeleton/Parched`, `monster/cubemob/SulfurCube`, `#undead` |
| Boss summons in trials | `TrialLogic.BOSSES` = dragon and wither → `not_allowed`. `ArenaRequests.FORBIDDEN_MOBS` = dragon | `mcb-body` |

**UNVERIFIED** (a trial or a later javap read settles each before its slice builds on it):

| Item | How it gets settled |
|---|---|
| Fireball speed and the tick window in which an attack catches it | L6 measurement: 20 ghast shots; log each fireball's position and velocity per tick, and whether a swing landed and the fireball turned |
| Dragon: crystal heal rate, the perch timing, dragon breath damage, how much the head takes against the body | L10 measurement in the End. Time how long each phase lasts and log `defense_step` damage by the part hit; finish the `EnderDragon.hurt(part,…)` javap read first |
| Wither: skull damage and blue-skull rate, the Wither effect level by difficulty | L9 pit trial, wither damage taken logged per source |
| Warden: melee damage after the difficulty scale, how it digs out | L11, one `/summon` in a sealed arena, `defense_step` hits logged |
| Shulker bullet: damage, levitation length, whether a shield blocks it | L8, 20 bullets taken with a shield up and 20 without |
| Ravager stun on a blocked bite | Abilities doc G4 (the shield-vs-ravager cell) |
| Sulfur cube: what it does at all | L5 first trial, observe only, then write a profile |
| Evoker fang patterns, vex count and lifespan | L4, logged from `defense_step` damage sources |
| Phantom geometry | Already listed as UNVERIFIED in COMBAT_MECHANICS §7 |

## 2. The ladder

Codes in the **Today** column: `M` MELEE, `S` SNIPE, `T` THROW, `C` CHARGE, `HB` HIT_AND_BACK, `Sh` SHIELDED,
`—` never engaged, **`none`** = no profile at all, so `Profiles.of` returns `HUNT` (it's treated as an animal: the
gap **LG1** below). **Crew** is the smallest crew we expect to win, an estimate the ladder measures. Kit `I` = iron
(sword, axe, bow and 64 arrows, shield, iron armor, food). Kit `E` = endgame (netherite with enchantments, potions,
golden apples, mace, wind charges, water bucket, pearls; elytra and rockets once A8 is done).

### Tier 1: overworld basics (kit I)

| Mob | What a top player does | Today | Missing | Scene | Crew |
|---|---|---|---|---|---|
| zombie, husk, zombie_villager | Sword or axe jump crits, shield up when hit, axe crits for 20 health | M,S | Nothing for 1v1. In a crew: crowding and swings into allies (§3) | flat, noon (husk: desert or summon) | 1 |
| drowned | Same on land. In water, a Loyalty trident, or step out onto land. Watch for its trident throw | M,S | A fight in water (the body swims badly). A drowned with a trident is an archer | flat + 3×3 pool | 1 |
| skeleton, stray, bogged, parched | Close in using cover, shield the arrows, crits. Or out-shoot it with a bow and strafe the draw. Stray: slowness arrows; bogged: poison | S,T,M; **parched none** | Profile parched like skeleton. Strafe at the draw (abilities doc 3.7). A shield-walk approach | flat | 1 |
| spider, cave_spider | Crits. Watch climbers on walls. Cave spider: poison, so milk or just speed | M,S | Nothing for 1v1. Cave spider: a spawner scene | flat; cave-spider spawner box | 1 |
| creeper | Hit-and-back with sprint knockback, or the bow. Never let it swell near allies or the base | S,C,T,HB | Wind push (A3). **Crew blast radius**: no bot stands within 3 of a swelling creeper except the one hitting it (§3) | flat | 1 |
| slime, magma_cube | Sweep the splits, back off the small ones. Magma: fire resistance not needed (contact only) | M,S | Sweep is sword-only and needs no sprint (mechanics §2). Measure the split-wave clear time | flat | 1 |
| witch | Rush it and keep hitting so it can't drink; the shield doesn't stop potions; milk for poison. In a raid, it comes first | M,S (THREAT 2.5) | Milk use in `UsePicker` (poison, weakness) | flat | 1 |
| silverfish, endermite | Sweep, don't mine infested stone, pillar out | M,S | Nothing (sweep) | flat | 1 |
| enderman | Don't look at it. Fight under a 2-high roof (it's 2.9 tall and can't follow) or stand in water. Arrows only make it teleport. Sword crits | M + noGaze | **Scene use**: `Scene` (abilities doc C1) offers a 2-high nook or water within reach, and `Tactics` prices a stand there. Never S or T at it (projectiles teleport it): drop S from any profile path that could reach it | flat with a 2-high roofed alcove | 1 |
| phantom | Hit it when it swoops in (it comes to you); bow while it circles; best of all, sleep | S,T | Melee timed to the swoop (a pure `SwoopLogic` from the sweep tick). Night scene | flat, midnight, `/summon` | 1 |

### Tier 2: overworld specials (kit I, then E)

| Mob | What a top player does | Today | Missing | Scene | Crew |
|---|---|---|---|---|---|
| pillager | Shield the bolts, close in, axe or sword. Or bow from cover | S,T,M | Shield-walk approach (shared with skeletons) | flat | 1 |
| vindicator | Shield (it has an axe: the shield gets disabled when it hits it, vanilla), a mace smash, axe crits | M,S | A mace smash (A2) for speed | flat; step-4 | 1 |
| evoker + vex | Rush it, sidestep the fang line, kill it first (vexes die without it after their timer); totem drop | S,T,M + first | Fang dodge: read `evoker_fangs` entities and step out of their cells (pure `FangLogic`) | flat | 1 |
| illusioner | Out-range it with a bow; its copies are fake | S,T,M | Ignore the duplicates (target by uuid; the picker already does) | flat (command-only mob) | 1 |
| ravager | Shield the bite (a blocked bite stuns it), then hit; a mace from height; fight it from a pillar | Sh,S,T | Verify the stun (G4). Smash (A2). In a crew, its bite throws bots into each other (knockback 1.5) | flat; step-4 | 1 (E) / 2 (I) |
| breeze | Melee only (projectiles bounce off); dodge its wind charges; a mace with its own bounces | M | Read incoming `breeze_wind_charge`s and deflect them with a swing (the same DEFLECT technique as the ghast, L6) or dodge; mace (A2, A3) | trial-chamber-like box, `/summon` | 1 |
| creaking | Don't fight it: find the heart (follow the particle trail or the pale-oak resin), break it, and the creaking dies. Looking at it freezes it | **none** | A **heart objective**: the target is a block (`creaking_heart`), not the mob. `Profiles` gains `Step.OBJECTIVE` (break a named block that the world view finds). Keep looking at the creaking while walking to the heart | pale garden or a built pale oak with a heart, night | 1 |
| sulfur_cube | UNVERIFIED (new mob): observe first | **none** | Profile it after the L5 observation | flat | ? |
| guardian | Out of the water: bow; in a monument: break line of sight between beams, sword in the water, doors for air | — | Fighting in water (Aqua Affinity, Respiration, Depth Strider read via enchantments, A0). Line-of-sight beam breaking. Stays avoided **unless ordered** (§4) | monument corner, or a built 9×9×5 water box | 1 |
| elder guardian | Milk the fatigue, or just fight; sword in the water; it doesn't chase | — | Ordered profile (§4). Milk in `UsePicker` (Mining Fatigue). Fighting in water | water box | 1–2 |
| zombie_nautilus, camel_husk | A mount and its rider: kill the rider first, then the mount (or tame it) | **none** | A rider/mount pick: `TargetPicker` takes the rider first | flat/ocean `/summon` | 1 |
| neutral animals (wolf, bee, iron golem, polar bear, llama, goat, panda, dolphin) | Leave them alone; fight back only if attacked; a golem means walk away | guard only | Nothing. Never on the ladder (realistic play), except the golem as an ordered PvE check | — | — |

### Tier 3: the Nether (kit E with fire resistance; a nether scene)

| Mob | What a top player does | Today | Missing | Scene | Crew |
|---|---|---|---|---|---|
| zombified_piglin | Leave it alone. If the group angers, fight from a 1-wide corridor and sweep | **none** (it's in `MELEE`/`UNDEAD` but has no profile) | A profile (M,S). **Group anger**: the guard never hits one unordered (realistic: a player doesn't). A corridor stand from `Scene` | nether flat | 1 |
| piglin | Wear one gold piece, barter, don't open chests or mine gold near it. If hostile, sword it; crossbow piglins: shield | **none** | A profile (S,M). Kit rule: one gold piece worn in the Nether (`wear()` slot choice, abilities doc C6) | nether flat | 1 |
| piglin_brute | Always hostile, axe 50 health. Shield, a smash, or the bow from height | M,S | A smash (A2) | bastion-like box | 1 |
| hoglin | Warped fungus in hand or placed keeps it off; crits or axe; its knockback toss throws you off edges | M,S | Use the fungus as a block repellent (`Scene` reads `#hoglin_repellents`). Edge safety against the toss (FallDamage) | crimson forest flat | 1 |
| zoglin | Like the hoglin, with no fear; it attacks everything | M,S | — | flat | 1 |
| blaze | Fire resistance, shield the fireballs, corner it behind a block, bow or crits when it lands; snowballs | S,T | Shield-the-volley timing (3 fireballs). Peek from cover | fortress-like box with a spawner | 1 |
| wither_skeleton | Smite sword; it can't fit through a 2-high gap (it's 2.4 tall); shield; milk the wither | M,S | Smite ranking (A1 done), a 2-high stand (the enderman nook logic), milk | fortress corridor | 1 |
| ghast | **Hit its fireball back**: reflected, it kills the ghast outright (1000). Otherwise bow at range; shield the blast | S,T | **DEFLECT technique** (L6): track the `fireball` entity, face it and swing when it's within reach, aimed along the line back to the ghast. New `Step.DEFLECT` first in the ghast's profile, then S,T | soul sand valley flat, `/summon` 30 blocks off and 10 up | 1 |
| strider | Passive | — | — | — | — |

### Tier 4: the End (kit E; End scene)

| Mob | What a top player does | Today | Missing | Scene | Crew |
|---|---|---|---|---|---|
| enderman (End) | As tier 1, but there are many, so look down (a pumpkin on the head) and stay away from the edge | M + noGaze | The edge/void hazard in `Scene` (FightLogic already refuses some drops). Pumpkin choice for the head slot | End island scene | 1 |
| shulker | Shield the bullets, melee when the shell opens; levitation: water bucket, slow falling or milk; fight on the ground | **none** | A profile (Sh,M,S). Plan for levitation: milk, or clutch the fall (A4 water clutch). A target fixed to a block face (it teleports) | End city box, `/summon` | 1 |
| endermite | Sweep | M,S | — | — | 1 |
| **ender_dragon** | Shoot the open crystals with a bow; pillar up to the caged ones and break the cage; then hit the head with sword crits on each perch; arrows at the head while it flies; dodge the breath; bring a water bucket and pearls. Any means is fair (Marc, Dec 18): beds and end crystals exploded at the perched head, bow only, sword only. The ladder keeps one cell per method, so the dragon falls to every weapon a player has and to the fastest way | — | Ordered fight (§4). `BossPlan` phases: CRYSTALS (bow at each crystal entity; pillar plus break the cage) → PERCH (melee the head part, or a bed/crystal blast in the `blast` cells) → STRAFE (bow at the head). The fight is on the real main End island with its pillars, caged crystals that heal the dragon, and the endermen around it; never an emptied scene. The dragon is many parts (entity parts are hit separately). Void safety | the real End (play server; respawn the dragon the player's way: 4 end crystals on the exit portal) | 1 (2 to be safe) |

### Tier 5: bosses and the Warden (kit E)

| Mob | What a top player does | Today | Missing | Scene | Crew |
|---|---|---|---|---|---|
| **wither** | Build it underground or in a pit (the blast is power 7 after 220 ticks: stand back). First half: bow and Smite V; second half (≤ 150 health): **arrows and wind charges do nothing**, so netherite Smite V crits, Strength II, golden apples, milk for the Wither effect | — | Ordered fight (§4). `BossPlan` phases: WAIT_SPAWN (≥ 10 blocks off until it explodes, verified at 220 ticks) → RANGED (S while ≥ ½ health) → MELEE (only M once `powered`). Health comes from the boss bar or the entity. Milk the Wither effect | a pit 3 deep and 15 wide (scene preset); building it the player's way (soul sand T + 3 skulls) is the **realistic** summon | 2 (1 for a top player) |
| **warden** | Avoid it: sneak, wool, no vibrations, leave. To kill it: Strength II, netherite Sharpness V or a mace smash, golden apples. The sonic boom ignores shields and armor (verified), so you stay in melee (it only booms after 200 ticks with no melee hit) or stay out of 15 across and 20 up. Also: pillar more than 20 up and shoot (every arrow adds +10 anger) | — | Ordered fight (§4). `BossPlan`: CLOSE (stay inside melee range so it never builds to a boom) or TOWER (pillar more than 20 up, then S); a mace smash with wind lift is the fast way (A2, A3). Never take Sh against the boom (it goes through). A crew hits from every side (knockback resistance 1.0, so it doesn't get pushed out of reach) | a sealed deepslate box 20×20×12 (the warden emerges from a summon there), darkness on | 4 (1 with E plus mace) |
| giant | Command-only, has no AI | none | Not on the ladder | — | — |

**LG1 (no profile falls back to HUNT).** `parched`, `piglin`, `zombified_piglin`, `shulker`, `creaking`, `sulfur_cube`,
`zombie_nautilus` and `camel_husk` have no `Profiles` entry, so `Profiles.of` gives `HUNT` (the animal path:
snipe-and-close for drops). Fix: every type in `Hostiles.HOSTILE` and `Profiles.UNDEAD` needs a profile. A test
(`ProfilesTest.everyHostileHasAProfile`) iterates the registry list, and a missing one fails the build. That is L1's
first commit.

## 3. Crews: 1 → 2 → 4 → 8 against one

What changes, and where it lives:

| Concern | 1v1 | 2 | 4 | 8 | Where |
|---|---|---|---|---|---|
| Target choice | own pick | `FOCUS` the one mob (trivial with one) | same | same | `TargetPicker` (focus weight 2.5 is already there) |
| **Melee slots** | 1 | 2 opposite sides | 4 at 90° | at most 4–6 in melee; the rest take ranged or stand by | new `Slots.around(target box, n, reach)` in `mcb-core/combat`: each bot claims an angle (a claim in `TeamBook` with an `angle` field). A bot with no slot takes S, or holds back at 6 blocks |
| Flank | — | the second bot takes the far side | | | `Directive.FLANK`; ring slots replace the ad-hoc flank |
| **Sweep into allies** | — | `doSweepAttack` excludes only `isAlliedTo` (the same vanilla scoreboard team) | | | Check whether `TeamBook.set` maps to a vanilla `PlayerTeam` (open Q1). If not: register the crew as a scoreboard team with `friendlyFire=false` (as a player server does), or price the sweep as harm when an ally is in its box |
| Arrows through allies | — | the line of fire clips a teammate | | | `FightLogic` line check: no release while an ally's box is within 0.6 of the arrow path (pure `LineOfFire`) |
| **Knockback into allies** | — | sprint knockback pushes the mob into a teammate's swing; this is harmless | ravager and warden hits throw bots into each other | | Slots keep 1.5 blocks between neighbours |
| Smash and wind splash | — | 3.5 radius hits allies (abilities doc 3.2 risk) | | | Already priced: no smash with an ally within 3.5 of the impact point |
| Creeper blast | — | only the bot hitting it stays inside 5; the others take S or wait | | | `Slots` for a creeper is size 1; the rest stand off at ≥ 6 |
| Role split | — | melee + melee | 2 melee + 2 ranged (vs fliers: all ranged) | 4 melee, 3 ranged, 1 medic | `TeamBook.ROLES` (vanguard, striker, medic) are already there; the crew planner assigns them by kit and target (`CrewPlan.of(target, kits)`, pure) |
| Revive / heal | — | a bot below the fight floor backs off and eats (UsePicker) | the medic throws a healing splash at an ally (UsePicker `throw` gains an *ally* target) | | `UsePicker` |
| Food hand-offs | — | after a fight: the existing hungry-teammate hand-off (commit 1275e329) | | | `handoff` (built) |
| Deaths | the fight ends | a dead bot's slot is freed and re-claimed | | | `TeamBook` claim TTL is already 300 ticks; free it on death at once |

**Which mobs need a crew at all.** Tiers 1–3 and the end mobs: none; the crew only buys time to kill. With the iron
kit, the ravager is likely 2. Bosses: wither 2, warden 4, dragon 1–2 (all estimates, which the ladder settles). The
2/4/8 cells for basics test the crew machinery (slots, friendly fire, focus), not whether the mob can be beaten.

## 4. Ordered fights against never-engaged mobs

Today: `Profiles` never engages `warden`, `guardian`, `elder_guardian`, `ender_dragon` and `wither` (the one list,
G2). But **`Tactics.orderedTactic` already fights them in plain melee with the best weapon** when an attack is
ordered. That's a naive plan that loses to a warden (boom after 200 ticks) and to a dragon (it flies). Design:

| Decision | Rule |
|---|---|
| O1. The avoid rule stays | With no order, a never-engaged mob is always avoided (the guard walks or escapes). Realistic: a player leaves the Warden alone unless they came for it |
| O2. Only an order starts a boss fight | An `attack` job naming the type or uuid (operator or arena), or an arena match whose wave lists it. The guard never picks one |
| O3. Its own profile | `Profiles.ordered(type)` returns a `BossProfile` (phases, each a step list plus an exit condition). `orderedTactic` uses it in place of the melee fallback. A never-engaged type with no `BossProfile` → `refused: no_boss_plan` (fail fast with a reason, not a doomed melee) |
| O4. Phases are state, not flags | `BossPlan.next(phaseState, observation)` is pure in `mcb-core/combat`. Wither: `WAIT_SPAWN → RANGED → MELEE` on `health/max ≤ 0.5`. Dragon: `CRYSTALS → STRAFE ⇄ PERCH`. Warden: `CLOSE` or `TOWER` by kit price. Guardian/elder: `LOS_BREAK + MELEE_IN_WATER` |
| O5. The fight op | The order carries `allow` = {the ordered type} and takes that type out of the avoid set (G2's single copy) for that fight only. Other never-engaged mobs that show up during the fight are still avoided |
| O6. Ends | Win, death, or the same failure twice (for example `no_reach: dragon perched out of reach` twice) ends with that reason. The phase timer is a loud cap (`BOSS_PHASE_TICKS`), never a silent retry |
| O7. Summons | `TrialLogic.BOSSES` stays for the plain `trial` op. A new `boss_scene` route (operator only, play instance only, never an MCP tool) builds the scene the player's way: a wither from a soul sand T + 3 skulls in a pit preset; a dragon respawn from 4 end crystals on the exit portal, which also rebuilds every pillar crystal and cage (the bots arrive on the island by the operator's `/execute in the_end` move and fight with the endermen that live there); the warden by `/summon` in the sealed box (shriekers would need hours of setup; the summon is the trial staging). `ArenaRequests.FORBIDDEN_MOBS` keeps the dragon out of arenas |

## 5. Trial harness changes (L0, Sonnet worker)

All in `scripts/combat-trial.py` plus `src/mclab/combat_trial.py` (lab tooling, so Python is allowed); scene building
in Java `TrialLogic` and the host `POST /trial`.

**CLI (new flags):**

| Flag | Meaning |
|---|---|
| `--crew 1,2,4,8` | A matrix axis: for each cell, N bots fight the one mob. Bots come from `--bots` (names) or are added as `trial1..N` through the host's add-bot route; removed at the end (only bots this run added) |
| `--tactic auto\|focus\|flank\|split` | The team directive posted before each trial (`set_teams` plus `tactic`); the default is `focus` for crews |
| `--ordered` | The trial posts an `attack` job at the mob (for bosses, required) instead of waiting for the guard |
| `--scene flat\|step-4\|pool\|alcove\|nether-flat\|fortress\|end-island\|end-city\|water-box\|pit\|warden-box\|end-fight\|corridor\|lava-ring` | A structured scene preset that `TrialLogic` builds (cleared and restored after); the default is `flat` |
| `--dimension overworld\|the_nether\|the_end` | The scene's dimension (bots are moved by the trial op the way an operator `/execute in … tp` stages it; never during a trial) |
| `--kit I\|E\|<cell>` | The kit presets of §2 (keeps `--weapons`/`--tier`/`--armor` for single-weapon cells) |
| `--time noon\|midnight`, `--weather clear\|rain\|thunder`, `--difficulty hard\|normal` | Staging, recorded in each row. Hard is the default for every cell (Marc, Dec 18: "we always play on hard") |
| `--ladder PATH` | Update the ladder file (default `results/companion/ladder.json`) |
| `--stop-after-identical 2` | Fail fast: a cell ends after 2 trials with the same failure `end` and `reason` (a loud, named cap) |

**Trial row (additions):** `crew` (N), `bots` (list of `{name, role, died, health_end, damage_taken, hits, items_used}`),
`deaths` (count), `ttk_s` (first engagement to the last mob dead), `scene`, `dimension`, `difficulty`, `ordered`,
`boss_phases` (`[{phase, start_s, end_s}]`), `fail_reason`.

**Cell summary (additions):** `wins`, `trials`, `ttk_median_s`, `ttk_p90_s`, `deaths_total`, `deaths_per_trial`,
`damage_taken_median`, `stopped_identical` (null or the reason).

**Ladder file** `results/companion/ladder.json` (committed, small; one entry per cell):

```json
{"schema": 1, "cells": {"zombie|crew=2|kit=I|scene=flat": {
  "tier": 1, "status": "passing|failing|untried|blocked",
  "best": {"wins": 10, "trials": 10, "ttk_median_s": 1.9, "deaths": 0, "trials_file": "results/companion/trials/20261219T…json", "sha": "…"},
  "last": {"…same shape…"}, "blocked_by": "A2|L6|null",
  "history": [{"at": "…", "wins": 9, "trials": 10, "ttk_median_s": 2.4, "deaths": 0, "sha": "…"}]}}}
```

`mclab ladder` (new subcommand) prints it as a table by tier × crew. `status` is `passing` when the cell meets its
slice's acceptance. A regression against `best` prints `REGRESSION` the way `--baseline` already does.

**Tests (offline):** `tests/test_combat_trial.py`: crew rows, the summary maths, the ladder merge (best/last/history),
the identical-failure stop, every scene preset name accepted, `--ordered` required for boss mobs. Java: a
`TrialLogicTest` for each scene preset (its cells are built and restored) and `boss_scene` refused off the play
instance.

## 6. Slice order (one merge each, branch per slice off `origin/main`)

Acceptance language: **win** = every target dead and no bot dead, unless the slice says otherwise. **10 trials** per
cell. Offline means unit tests plus a sim fight in `mcb-core/sim` where a body model exists.

| # | Slice | Needs first | Offline | Live acceptance |
|---|---|---|---|---|
| L0 | **Harness** (built Dec 18, live run pending): crew N, ladder file, scenes `flat`/`step-4`/`pool`/`alcove`, identical-failure stop, mechanics §14 | — (runs alongside A2) | §5 tests | one `zombie` crew 1/2/4/8 run writes the ladder |
| L1 | **Basics**: zombie, husk, skeleton, stray, spider, creeper at 1/2/4/8; LG1 profiles; `Slots`, `LineOfFire`, scoreboard-team friendly fire | L0 | `ProfilesTest.everyHostileHasAProfile`, `SlotsTest` (n=1..8 angles, creeper size 1), `LineOfFireTest`, a sim of 4 bots vs a zombie with no ally hits | every cell ≥ 9/10 wins, 0 deaths, 0 ally hits; crew ttk falls as the crew grows (2 < 1, 4 ≤ 2) until slots fill |
| L2 | **Overworld rest**: drowned, zombie_villager, bogged, parched, cave_spider, slime, witch, silverfish, endermite, enderman (alcove), phantom (night) | L1 | `TacticsTest` enderman never S; alcove stand priced; milk use; `SwoopLogicTest` | ≥ 9/10, 0 deaths, crews 1 and 4 |
| L3 | **Illagers**: pillager, vindicator, evoker+vex, illusioner, ravager (I and E kits) | L1; A2 for the E vindicator/ravager cells | `FangLogicTest`, shield-walk test | ≥ 9/10, 0 deaths; ravager kit I with crew 2, kit E with crew 1 |
| L4 | **Ordered-fight framework** (§4 O1–O7) plus guardian and elder guardian | L1; A0 (water enchantments) | `BossPlanTest` (phase transitions), `TacticsTest` unordered boss → avoid, ordered with no plan → `no_boss_plan`; a fight op test that a second never-engaged mob is still avoided | water-box guardian ≥ 9/10, elder ≥ 8/10 at crew 1 and 2 |
| L5 | **Trial-chamber and new mobs**: breeze, creaking (heart objective), sulfur_cube (observe, then profile), zombie_nautilus, camel_husk | L1; A3 for a fast breeze | `ObjectiveTest` (heart found and broken, the creaking watched) | ≥ 9/10; creaking killed only by breaking the heart |
| L6 | **Nether + DEFLECT**: measure the fireball, then `DeflectLogic` (mod, pure), ghast, blaze, magma cube, piglin (gold rule), zombified piglin (never unordered), brute, hoglin (fungus), zoglin, wither skeleton | L1; the nether scenes | `DeflectLogicTest` against the measured table; `TacticsTest` ghast → DEFLECT first; piglin kit wears gold | ghast ≥ 9/10 with **at least half the kills by reflection**; the rest ≥ 9/10, 0 deaths |
| L7 | **End mobs**: endermen (End), shulker, endermite | A4 (water clutch) or milk; L0 end scenes | levitation plan tests | ≥ 9/10, 0 deaths, no void falls |
| L8 | **Wither** (ordered, pit, phases) | L4, L6 (Smite, fire, milk) | `BossPlanTest` wither phases; sim of the half-health switch | crew 2: ≥ 8/10 wins, ≤ 1 death total over the 10; crew 1 and 4 measured |
| L9 | **Ender dragon** (ordered, crystals, perch) on the real main island: every healing crystal broken (caged ones by pillar and cage break), endermen present | L4, L7; A4 for safe pillars and clutches | dragon phase tests; crystal-cage pillar plan; bed/crystal blast plan (the blast lands on the perched head, the bot outside the radius) | crew 1, cells `bow`, `sword`, `blast` (beds and end crystals), `kit E`: each ≥ 8/10 wins, 0 void deaths, every pillar crystal destroyed; times recorded per method |
| L10 | **Warden** (ordered, CLOSE/TOWER, mace) | L4; A2 + A3 (smash and wind lift) | `BossPlanTest` (boom timer: the plan never lets 200 ticks pass without a melee hit in CLOSE); the TOWER height is > 20 | crew 4 kit E: ≥ 8/10, ≤ 1 death; crew 1 measured |
| L11 | **Speed pass**: re-run the ladder after A8 (elytra), A9 (pearl, dive smash), A11 (chains). Dragon and warden with dive smashes | A8, A9, A11 | chain sims (abilities doc A11) | each boss cell's median ttk drops, with no worse wins or deaths |
| L12 | **PvP mirror**: every technique from the ladder in an arena round against a player-driven opponent | L1–L10 | — | per technique, one arena round |

Interleaving with the abilities doc: L0–L1 run now beside A2. L2 and L3 come next (A2 is merged by then). L4 needs
only A0. L5 wants A3. L7 waits for A4. L8–L10 come after A2/A3/A4. L11 comes after A8/A9/A11. Nothing here changes
the A-slice order.

## 7. Risks

- **Crew fidelity**: 8 bodies around one mob is a crowd problem first (paths, slots, pushing). Slots keep it under
  control; if a slice shows a slot fault, the fix goes in `Slots`/`TargetPicker`, never a cap on crew size.
- **Scenes take time to build**: monuments, fortresses and the End are real places. Presets are small structured
  builds, cleared after. The dragon fight uses the real End on the play server only.
- **Difficulty shifts every number** (skeleton intervals already vary, mechanics §7). The ladder records it; hard is
  the default (Q2, decided).
- **Boss damage to the world**: the wither breaks blocks (blue skulls even break obsidian). The arena
  `BlockGriefMixin` protects arenas; the pit preset is sacrificial and restored.
- **New 26.x mobs** (sulfur cube, parched) have unknown behavior: observe before writing a profile.

## 8. Open questions for Marc

1. **Friendly fire**: should a crew be a vanilla scoreboard team with `friendlyFire=false` (what a player server does;
   sweeps and arrows then spare allies), or should bots fight with friendly fire on and price every ally hit?
2. **Difficulty** (decided Dec 18): hard, always. Every ladder cell runs on hard.
3. **Warden summon**: is a `/summon` in a sealed box acceptable staging, or should trials raise it the player's way
   (shriekers, several shrieks)?
4. **Endgame kit E**: is a fully enchanted netherite kit plus potions fair for the boss cells (the operator `/give`
   rule), or should bosses be fought only with gear the bots made themselves?
5. **The dragon by any means** (decided Dec 18): beds and end crystals are in, and so are bow only and sword only.
   The dragon must fall to every weapon a player has, and the fastest way is measured too. The fight is on the real
   main island: the bots break every healing crystal, caged ones included, with the endermen around them.
