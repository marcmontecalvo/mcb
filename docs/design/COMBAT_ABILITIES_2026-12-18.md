# Combat abilities and advanced movement (2026-12-18)

Status: design. Nothing here is built. It covers the phase after the current build work: Loyalty
(open item `#100`), mace smashes, wind charges, trident Riptide and Channeling, elytra flight with rockets, advanced
movement, and a short list of stranger techniques. It ends with the tuning gaps that come first and the slice order.

Standing rules this design keeps:
- **What would a player do.** Every technique is something a skilled survival player does with items they hold. No
  teleports, no invented physics. The operator may `/give` items. A lab trial may set the weather and spawn mobs:
  that is staging the scene, not the bot cheating.
- **Abilities are always on.** No ability flag, per task or per test. A technique is available when the body holds
  what it needs, and the decider or planner **prices** it against the alternatives (ARCHITECTURE_CONTRACTS:
  "costs, not switches").
- **Java only.** Deciders in `mcb-core`, the per-tick technique in the mod. No Python copy, no fallback.
- **Fail fast with a reason.** A technique that fails twice the same way ends its fight or leg with that reason and
  the decider picks again from the world as it is. No retry caps that strand the planner; loud caps are fine.
- **One owner per body** (`docs/design/BODY_AGENDA_2026-12-18.md`). The guard and every fight are agenda stops or
  the body's own route. Nothing drives a body it does not own.

## 1. Ground truth: Minecraft 26.3

The server is **26.3** (`config/dependencies.lock.json`: `"minecraft": "26.3"`, Fabric loader 0.19.5, fabric-api
0.164.0+26.3). The numbers below come from `javap` on
`~/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft/minecraft-merged-deobf/26.3/minecraft-merged-deobf-26.3.jar`
and the enchantment JSON inside it, read on Dec 18. They extend `docs/COMBAT_MECHANICS_26.3.md`; slice 2 moves them
there as sections 9 to 13.

| Mechanic | Verified value (26.3) | Where |
|---|---|---|
| Mace stats | `DEFAULT_ATTACK_DAMAGE 5` (6 with the player's base 1), `DEFAULT_ATTACK_SPEED -3.4` (0.6/s, 33.3-tick cooldown) | `MaceItem` constants |
| Smash condition | `canSmashAttack`: `fallDistance > 1.5` and `!isFallFlying()` | `MaceItem.canSmashAttack` |
| Smash bonus | fall `d` ≤ 3: `4d`; 3 < d ≤ 8: `12 + 2(d-3)`; d > 8: `22 + (d-8)`; plus Density per block | `MaceItem.getAttackDamageBonus` (ldc 3.0, 8.0, 4.0, 12.0, 2.0, 22.0) |
| After a smash | attacker's vertical speed set to 0.01, `setIgnoreFallDamageFromCurrentImpulse(true, impactPos)`: the fall that carried it there does no damage | `MaceItem.hurtEnemy` |
| Smash splash | knockback radius 3.5, power 0.7; heavy-smash sound past 5.0 fallen | `SMASH_ATTACK_KNOCKBACK_RADIUS`, `_POWER`, `_HEAVY_THRESHOLD` |
| Density | +0.5 damage per fallen block per level (`base 0.5, +0.5/level`), max V | `enchantment/density.json` |
| Breach | armor effectiveness −15% per level, max IV; exclusive with Density and Smite (`#exclusive_set/damage`) | `enchantment/breach.json` |
| Wind Burst | after an attack with `fall_distance ≥ 1.5` and not flying: an explosion at the attacker, radius 3.5, knockback ×1.2 / 1.75 / 2.2 (I–III): the attacker bounces up again | `enchantment/wind_burst.json` |
| Wind charge | thrown at 1.5 (`PROJECTILE_SHOOT_POWER`), burst radius 1.2, `JUMP_SCALE 0.25` | `WindChargeItem`, `WindCharge`, `AbstractWindCharge` |
| Elytra glide | `updateFallFlyingMovement` constants: lift `0.75·cos²(pitch)`, dive conversion −0.1, 0.04 and 3.2 (climb from speed), 0.1 (turn toward look) | `LivingEntity.updateFallFlyingMovement` |
| Elytra wear | one durability every 20 gliding ticks (`hurtAndBreak(1, CHEST)`); `canGlide` before each tick | `LivingEntity.updateFallFlying` |
| Wall hit | `flyIntoWall` damage = horizontal speed lost × 10 − 3 | `LivingEntity.handleFallFlyingCollisions` |
| Rocket boost | while gliding, each tick: `v += look·0.1 + (look·1.5 − v)·0.5` | `FireworkRocketEntity.tick` |
| Start a glide | `Player.tryToStartFallFlying()` (airborne, not in water, `canGlide`) | `Player` |
| Riptide | release only `isInWaterOrRain && !isPassenger`, else nothing happens; a Riptide trident is never thrown; spin strength `1.5 + 0.75·(level−1)`; exclusive with Loyalty and Channeling | `TridentItem.releaseUsing`, `enchantment/riptide.json`, `Catalog` (`mcb-core/arena`, once `KitPolicy`) |
| Channeling | on a hit by a **thrown** trident (`direct_attacker` is `minecraft:trident`) while `thundering` and the victim `can_see_sky`: summons a lightning bolt on the victim; also on a lightning rod under open sky | `enchantment/channeling.json` |
| Loyalty | return acceleration `1.0 + 1.0·(level−1)`; recall rules in COMBAT_MECHANICS §6 | `enchantment/loyalty.json` |

**Not verified yet** (each slice that relies on one measures or reads it first, and records it):
- Wind charge on the thrower: the height a self-launch gives (standing, jumping, sprint-jumping), its use cooldown
  (vanilla 1.21 uses a 0.5 s `use_cooldown` component; the 26.3 `Items` registration was not traced), and whether its
  impulse also sets the "ignore fall damage from current impulse" context (no `Impulse` call was found in
  `ServerExplosion` or the wind-charge classes; it may sit in `Explosion` knockback or `Player`).
- Riptide spin length and the launch speed scale; whether a spin hit deals damage to what it touches.
- Lightning bolt damage, fire and its entity box; what it converts (vanilla: creeper → charged creeper, villager →
  witch, pig → zombified piglin, mooshroom colour, item drops burn).
- Glide drag factors (0.99 / 0.98 in vanilla) and the minimum speed at which a wall hit hurts.
- Ender pearl landing damage and cooldown; whether a Loyalty trident returns from the void.
- Whether `isRainingAt` is false in dry biomes (desert, savanna, badlands): Riptide and Channeling depend on it.

## 2. Where each part sits

The code already splits combat in three, and every ability below follows the same split:

| Layer | Module / file | Owns | Tests |
|---|---|---|---|
| **Choice** (which technique, which weapon, whether to fight) | `mcb-core/combat`: `Tactics`, `Profiles`, `Weapons`, `Guard`, `TargetPicker`, `UsePicker`; `mcb-core/companion`: `AttackJob`, `Defender`, `GuardLayer` | pure decisions from inventory, vitals, foes, the world view | JUnit in `mcb-core/*/src/test` (`TacticsTest`, `AttackJobTest`, `GuardLayerTest`, sim fights in `mcb-core/sim`) |
| **Technique** (tick by tick: aim, timing, jumps, uses) | `mcb-body`: `BodyEntity.AttackTask` with pure helpers `FightLogic`, `CritForecast`, `LanceLogic`, `ThrowLogic`, `ShieldLogic` | the `fight` op; one style per `FightOrder.Style` | `mcb-body/src/verification` (`FightLogicTest`, `CritForecastTest`, ...) and live trials (`scripts/combat-trial.py`) |
| **Movement** (getting somewhere) | `mcb-core/route` (`RoutePlanner`, `RouteMotor`, `StepMotor`, `FallDamage`, `RouteGeometry`), `mcb-core/nav` (`Navigator`, `Abilities`, `Walk`), `mcb-core/sim/physics/PlayerPhysics` | edges, their costs and the motors that follow them | `RoutePlannerTest`, goldens under `mcb-core/golden/`, `PlayerPhysics` sims, planner A/B fixtures (skill `mcb-planner-ab`) |

Decisions for this phase:

**C1. A technique is a `FightOrder.Style`; the choice stays in `Tactics`.** New styles: `SMASH` (mace from height),
`RIPTIDE` (spin into the target), and `THROW` gains Channeling. `Tactics` keeps picking from the target's
`Profiles` steps; it gains a `Scene` input (what the ground round the target offers: perches, open sky, water, rain,
thunder), computed once per look by a pure `Scene.read(WorldView, self, target, sky)` in `mcb-core/combat`. Reason:
today `Tactics.tactic(target, inventory, loyal)` sees only the inventory; a smash or a Riptide depends on the place.

**C2. Height for a smash is priced, never assumed.** `Lift` in `mcb-core/combat` lists the ways up and their cost in
ticks and items: a perch the body can walk to (`LEDGE`), a wind-charge launch (`WIND`), a short scaffold or block
pillar (`PILLAR`, the existing pillar-up edge), an elytra climb (`GLIDE`, slice 9). The decider takes a smash only
when its expected damage per tick beats the best ground technique (`Weapons.dps`, `Tactics.killTicks`) **and** the
miss is survivable: the fall from the chosen height, by `FallDamage`, leaves health above the fight floor, or the body
holds a way to cushion it (water bucket, wind charge, elytra). This is the memory rule "fall-damage-aware descent"
applied to attacks.

**C3. Flight is navigation, not combat.** Elytra travel is a leg kind of the navigator (`WALK`, `FLIGHT`), planned by
a new coarse `FlightPlanner` in `mcb-core/route` and followed by a `GlideMotor` beside `RouteMotor`. The navigator
prices a flight leg (ticks, rockets, elytra wear, launch and landing walks) against the walk and takes the cheaper.
A body with an elytra and rockets in its bag always has the option; nothing turns it on.

**C4. Airborne is never a break, and a NOW stop lands the body first.** Body agenda A1 lists what is not a break
(placing, a pillar climb, a scaffold column). Added: a glide, a rocket climb, a Riptide spin, a wind-charge launch,
and the fall of a smash. A `NOW` stop (danger) posted while the body is airborne does not cancel the action: the
motor finishes the airborne phase at once (`GlideMotor` lands at the nearest safe cell; a smash completes its fall)
and the stop starts on the ground. Reason: cancelling a glide is a fall from cruise height, the one thing a player
never does. The landing has a deadline (`LAND_TICKS`, a named loud cap); past it the leg fails `no_landing` with
the cells it tried.

**C5. New sensors on the `Body` port** (`mcb-core/base`), mapped by `LiveBody` and simulated by `SimBody`:
- `Inventory.Stack.enchantments` (id → level) and per-stack durability left: Loyalty, Riptide, Channeling, Density,
  Breach, Wind Burst, Sharpness/Smite/Bane, Protection and Feather Falling (the last two feed `FallDamage.Body`).
  The mod's `observe()` rows already carry `enchantments` (BODY_ACTION_OPS "enchantments"); only the core type lacks
  them (FIX_PARITY_MATRIX A9).
- `Pose`: `fallDistance`, `gliding`, `spinning` (auto-spin attack), and the motion vector.
- `Body.sky()`: `Sky(rainingHere, thundering, skyOpen)` at the feet (`isRainingAt` covers dry biomes).
- `Body.cooldown(item)`: ticks left on an item's use cooldown (wind charge, ender pearl).
- Worn pieces by slot (chest: chestplate or elytra) so a decider can see what is on.
- Thrown tridents the body owns, through `JobContext.entities()` (owner field): where the Loyalty trident is.

**C6. New body actions.** Most techniques run inside the existing `fight` op as new styles (C1). Outside a fight:
- `Body.wear(item, Slot)`: put this piece on (elytra for a flight, back to the chestplate after). Today `wear()`
  dresses the best armor only.
- A flight leg runs inside the `goto` op as the navigator's `FLIGHT` leg kind (C3); no new top-level op.
- Route edges that use an item (`WIND_JUMP`, `RIPTIDE`, `CLUTCH`, `PEARL`) execute in `StepMotor` as planned edits
  do now: one bounded action, outcome `edits_ready` or `needs_replan`.

## 3. The abilities

### 3.1 Loyalty trident (`#100`, finish)

**A player** throws a Loyalty trident from range at what keeps away (skeletons across a ravine, a pillager, a
drowned in water), swings a sword at what closes in while the trident flies home, and never throws a trident without
Loyalty unless they mean to go and fetch it.

**Mechanics.** Throw after a ≥ 10-tick draw at 2.5 b/t, 8 base damage (COMBAT_MECHANICS §6); Loyalty returns it once
it has hit or stuck for 4 ticks, faster per level.

**Code.** `Tactics.throwPlan` and `Style.THROW` exist; `BodyEntity.throwTrident` exists. The gap is that
`Inventory.Stack` carries no enchantments, so `AttackJob` (lines 434, 469, 493) and `GuardLayer` pass `loyal = false`
and the trident is swung. Change: C5's `enchantments` on `Inventory.Stack`; `Tactics.loyal(Inventory)` reads it;
`AttackJob`, `Defender` and `GuardLayer` pass the real flag. No decider change beyond that.

**Body side.** `LiveBody` maps the observe rows' `enchantments` into `Inventory.Stack`. The fight op already keeps
the band and meets a closer with the backup weapon.

**Tests.** `InventoryTest` (enchantments parsed, copied, absent = empty); `TacticsTest`
`aLoyalTridentInTheInventoryIsThrownAtASkeleton` (port of the Python test named in FIX_PARITY_MATRIX A9);
`AttackJobTest` and `GuardLayerTest`: a Loyalty trident in the bag gives a `THROW` order, a plain one a melee order.
**Live:** `combat-trial.py` trident cell against one skeleton, 10 trials: ≥ 9 killed, `shots > 0` in each fight
report, the trident back in the bag after every trial.

**Risks.** A trident stuck in a block the body cannot reach is still recalled (Loyalty ignores walls); one thrown
into the void may not come back (unverified): the fight refuses the throw when the line passes over the void
(arena edges).

### 3.2 Mace smash from height

> **Decided Dec 18 (Marc): the mace is an opener, never a ledge hunt.** A player does not walk to a 4-6 high ledge
> or pillar up to drop on a zombie: two axe crits kill it sooner. The mace is used for the **first blow** after a
> **wind-charge launch** (3.3) or an **elytra dive** (3.8), then the body **switches to the sword or axe** for the
> rest. So: no perch search, no walk to a ledge, no `Lift.LEDGE` or `PILLAR`; the lifts are `WIND` (the jump launch) and
> `WIND_STAND` (the standing one, lower and sooner down), later the dive. The
> strike-in-fall core (smash table, timing the blow before landing, the fall forgiven on a hit, the swap back to the
> finisher) stays and is what 3.3 and 3.8 build on. The perch text below is kept as history, superseded by this note.

**A player** with a mace jumps or drops onto a target from a ledge, a pillar or a wind-charge launch: one smash from
5 blocks does 6 + 16 = 22 (a zombie, a skeleton, a vindicator dead in one blow; a ravager or a player in armor two or
three). On flat ground with nothing to drop from, a mace is a slow club (6 damage, 33-tick cooldown, crit 9), so a
player then fights with the sword and keeps the mace for the ledge. They prefer the mace over the sword when: the
target is big (ravager, warden chosen as a fight, an armored player: Breach), the target stands below them already
(a mob at the foot of a wall they hold), or several mobs bunch up (the 3.5 smash knockback spreads them).

**Mechanics.** §1: `fallDistance > 1.5`, not gliding; damage by fallen blocks; the fall is forgiven on a hit; on a
miss the full fall damage applies. A jump alone gives ~1.25 blocks of fall: **no** smash from a plain jump on flat
ground, so a mace on the flat is a crit weapon only (`Weapons.CRIT` applies to its base 6).

**Code.**
- `mcb-core/combat/Weapons`: `Kind.MACE` (damage 6, cooldown 33.3, crits); `Weapons.smash(fall, density)` the §1
  formula; `MELEE_RANKED` keeps the mace last on the flat (its plain `dps` is low), which is right.
- `Profiles`: a new `Step.SMASH` placed first for brutes (`ravager`, `vindicator`, `zombie` groups, `warden` when
  ordered), and after `MELEE` for the rest; `Tactics.step(SMASH)` returns a plan only when `Scene` (C1) holds a
  `Lift` that is cheaper than the ground kill and survivable (C2).
- `Tactic` gains `perch` (a cell to drop from, or null for a wind lift) and `lift` (`LEDGE`, `WIND`, `PILLAR`).
- `AttackJob` / `Defender`: unchanged flow; the plan carries the perch, and a settled fight's report says
  `smashes`, `smash_damage`, `fall_taken`.
- `FightLogic` caps: `MAX_DROP = 3` and `MAX_DY = 6` stop the fight op from stepping off anything higher. For a
  `SMASH` style the drop is priced by `FallDamage` against the health floor instead (a loud cap stays: never a
  drop the body would not survive).
- Route/nav: walking to a perch is an ordinary `goto` to a stand cell (`Goal.near`), which the attack job already
  does for far targets; no planner change.

**Body side.** A `SmashLogic` (pure, `mcb-body`, like `LanceLogic`) runs the technique: hold position on the perch
facing the target, wait while it closes (it comes to the body), step off with a forward input timed so the body
meets the target's box before landing (the `CritForecast` scene model already predicts a fall's path; reuse it),
swing when `fallDistance > 1.5` and the target is within reach. `strike` swaps to the mace for the fall and back to
the sword on the ground.

**Tests.** `WeaponsTest`: the smash table (fall 2, 3, 5, 8, 10, with Density 0 and 5) against the §1 formula;
`TacticsTest`: mace and sword on flat ground → sword; mace with a 4-block perch beside a zombie → `SMASH`; perch
whose miss would take the body below the floor → no smash; `SmashLogicTest`: the drop is timed to hit (forecast
lands inside the target box), a target that walks off the line aborts the drop before the edge. Sim: a
`SimFight` scene with a zombie at the foot of a 4-block step: one hit kills, the body takes no fall damage.
**Live:** a new trial scene "step-4" (a 4-high stone step, mob spawned at its foot): mace vs zombie and vs
vindicator, 10 trials each: ≥ 9 killed, median one smash per kill, no fall damage on a hit, no deaths. Then the
DECISIONS entry "a mace is not offered until `CombatLogic` knows its smash attack" is closed and the mace becomes a
kit part (`ui/src/kits.ts`, the mod's kit catalog in `mcb-core/arena` `Catalog`).

**Risks.** A miss costs the whole fall: the survivability check is the guard. Mobs that do not come to the body
(skeletons) leave a perch useless: `SMASH` is not in their profile. Knockback 3.5 hits teammates near the target:
the decider does not smash when a teammate is within 3.5 of the impact point.

### 3.3 Wind charges

**A player** uses wind charges three ways: (1) **lift**: throw one at their feet while jumping to go up 12 blocks
(to smash with a mace, or to climb a ledge without placing blocks); (2) **push**: throw one at a creeper or a mob
near a cliff, lava or the void to knock it away or off; (3) **cushion**: throw one at the ground just before a long
fall lands (vanilla 1.21 resets the fall from the impulse point; unverified on 26.3). They choose a wind lift over a
pillar when time matters (mid-fight) and over a ledge when no ledge is near.

**Mechanics.** §1: thrown at 1.5, burst radius 1.2; the burst's knockback on the thrower scales by
`JUMP_SCALE 0.25` on top of the explosion. Heights and cooldown are measured (Dec 21, 20 throws
each): 6.07 blocks standing, 12.09 jumping, 10 ticks (COMBAT_MECHANICS §15, with the timing of the throw).

**Code.**
- Lift for a smash: `Lift.WIND` in `mcb-core/combat` with the measured height table; `Tactics.step(SMASH)` can then
  smash on flat ground when a wind charge is held. This is the common real-player mace fight.
- Push (landed in the body, not as a `UsePicker` use: it hangs on ticks and on terrain only the body sees):
  `WindPusher` throws at a creeper that has started to swell and that the body cannot outrun, or at a foe whose computed
  flight ends in the void, lava or a deadly fall. It runs in the fight and in the escape. `Guard` gains no action kind.
- Climb edge: `RoutePlanner` gets a `WIND_JUMP` edge (rise up to the measured height onto a standable cell, no
  blocks placed), priced in ticks plus an item cost like scaffolding (`Abilities` adds `windCharges`). It competes
  with pillar-up; `WalkRules.reserved` keeps the owner's charges out of reach as it does for blocks.
- Wind Burst mace: `SmashLogic` keeps swinging on each bounce while a target is under it (verified: the post-attack
  burst needs fall ≥ 1.5 and not flying, so a bounce that falls 1.5 again smashes again).

**Body side.** A `use_pulse` with the charge in hand, pitch set: the controls exist (`BodyRuntime.Controls`
`pitch_delta`, `use_pulse`, `hotbar_slot`). Needs `Body.cooldown(item)` (C5) and `Pose.fallDistance`.

**Tests.** `WindLogicTest` (pure, `mcb-body`): aim straight down with a jump gives the lift input.
`WindPushTest`: a push aims at the foe's near side (COMBAT_MECHANICS §16) and is flown to its landing. `RoutePlannerTest`: a 6-high wall with a wind charge in the bag plans `WIND_JUMP`
over a pillar when the pillar costs more; with none held, the pillar. `TacticsTest`: mace + wind charge on flat →
`SMASH` with `lift WIND`. **Live:** the measurement run (table committed); trial "flat" mace + 8 wind charges vs
zombie, 10 trials: ≥ 9 killed in ≤ 2 smashes; creeper push: 10 creepers, 0 explosions within 3 blocks of the body;
a walk up a 6-high cliff with charges uses `WIND_JUMP` and places no block.

**Risks.** A self-launch next to a ceiling hurts (head hit, no lift): `Scene` checks headroom of the measured
height. Wind charges trigger doors, buttons and trapdoors near the burst (`block_interaction: trigger`): no throw
within 2 blocks of a door the walk keeps shut (`WalkRules` doors). Pushing a mob into a teammate's build site or off
the base is antisocial: push only towards hazards away from protected cells.

### 3.4 Trident Riptide (water or rain)

**A player** with a Riptide trident in rain or water launches themselves at a target to close a gap (a skeleton
across water, a drowned), escapes upward out of a fight, or travels fast along a river or across the sea. In dry
weather on land the Riptide trident does nothing (it cannot be thrown), so a player carries a Loyalty trident too.

**Mechanics.** §1: only in water or rain, never thrown, launch strength `1.5 + 0.75·(level−1)` along the look; spin
length and hit damage unverified.

**Code.**
- `Weapons`: a Riptide trident is a melee trident when dry (9 damage) and a launcher when wet.
- `Tactics`: `Style.RIPTIDE` (a gap closer then melee with the trident or the backup) when `Scene.wet` and the
  target is more than `RIPTIDE_MIN` blocks off across ground the body would otherwise walk round; ranked after
  `SNIPE` and `THROW`.
- Route: `RoutePlanner` `RIPTIDE` edge for a body standing in water or under rain: a launch along a free line to a
  standable or water cell (the landing priced by `FallDamage`; water landing as today). In open water it beats
  swimming by an order of magnitude; the planner picks it by cost.
- Escape: `Guard`'s `ESCAPE` may launch upward out of a crowd when wet; landing is a planned cell.

**Body side.** Hold use ≥ 10 ticks with the look set, release. `Body.sky()` and `inWater()` say whether it works.
Two tridents in the bag: `holdWeapon` must pick the right one by its enchantments (C5).

**Tests.** `TacticsTest`: dry → no `RIPTIDE`; rain + far skeleton → `RIPTIDE`; Riptide never chosen for `THROW`.
`RoutePlannerTest` with a `Sky` fixture: a 30-block lake crossing plans `RIPTIDE` edges in rain, swims in dry
weather. **Live:** trial in rain (`/weather rain` staging) at a pond: Riptide vs skeleton across the water, 10
trials ≥ 9 killed; a 64-block river leg in rain faster than the swim baseline by ≥ 3×.

**Risks.** Rain stops mid-leg: the edge is checked at launch; a stranded body walks or swims on. A launch into a
wall hurts like an elytra wall hit; the edge needs a free line. Dry biomes have no rain (§1 list).

### 3.5 Trident Channeling (thunderstorm)

**A player** in a thunderstorm throws a Channeling trident (usually also Loyalty) at a mob under open sky: the
lightning adds damage and fire. They never do it to a creeper (it becomes charged), near villagers (witches), pigs
(zombified piglins, which then fight back in a group), their own pets, or a teammate, and not near their wooden
house.

**Mechanics.** §1: thrown trident hit, `thundering`, victim `can_see_sky`. Lightning damage and conversions
unverified on 26.3 (vanilla: 5 damage, sets fire, the conversions listed in §1).

**Code.** `Tactics.throwPlan` gains a `channel` flag when `Scene.thunder && Scene.targetSkyOpen` and a Channeling
trident is held; `Profiles` lists the targets never channelled (`creeper`, and every target whose lightning box
holds a villager, pig, mooshroom, tamed animal, teammate or the body itself). The throw is otherwise the Loyalty
throw. Lightning-set fire near protected cells (a build) refuses the channel.

**Body side.** `Body.sky()` (thunder, sky open at the target's cell: the world view's heightmap). No new action.

**Tests.** `TacticsTest`: storm + zombie in the open → channel; creeper → never; villager within the lightning box
→ plain throw; under a roof → plain throw. **Live:** thunder staged (`/weather thunder`), 10 zombies in the open:
the fight report counts lightning hits, kills ≥ 9, no conversions, the body never burns.

**Risks.** Lightning can ignite the body's surroundings (grass fires spread to wood): the decider refuses when a
flammable protected cell is within the box. Storms are rare in play; the value is small. That is why it is late.

### 3.6 Elytra flight with firework rockets

**A player** flies long distances: rockets to climb to cruise height, glide, a rocket now and then to hold speed,
land on an open, flat, known spot. They fly when the trip is long (hundreds of blocks), over water, ravines or
mountains, and walk when it is short, underground, under a roof or through a forest. They swap the elytra for the
chestplate after landing if a fight is likely. They carry a few spare rockets and turn back or land when the elytra
is about to break.

**Mechanics.** §1: start a glide airborne with `tryToStartFallFlying`; glide physics from
`updateFallFlyingMovement`; a rocket accelerates along the look; one durability per 20 ticks; wall hits hurt by
lost speed. Rockets with firework stars explode on the user: only plain rockets (no `explosions` component) are
used for flight.

**Code.**
- `mcb-core/route/FlightPlanner` (pure): a coarse plan over the world view's heightmap: launch cell (open sky,
  a jump or a drop), climb (rockets), cruise altitude (known terrain max + margin along the line), glide segments,
  and a landing cell (standable, known, sky open, flat approach). Unknown terrain along the line is priced as risk
  and raises the cruise altitude; an unknown landing area is never chosen (D3: unknown is never support).
- `mcb-core/route/GlideMotor` (pure, beside `RouteMotor`): per-tick pitch and yaw toward the next segment, rocket
  pulses when speed or height drops below the plan, the flare and touch-down. It reports `done`, `needs_replan`
  (blocked line, rockets out, elytra low), or `no_landing`.
- `mcb-core/nav/Navigator`: a `FLIGHT` leg kind; the planner compares `walk cost` with `launch walk + flight +
  landing walk + item price (rockets, elytra wear)`. Items the owner reserves (`WalkRules.reserved`) are never
  spent. Agenda: C4 (airborne is not a break; a NOW stop lands first).
- `mcb-core/sim/physics/PlayerPhysics`: a glide mode porting `updateFallFlyingMovement` and the rocket boost, so
  `GlideMotor` runs against vanilla physics offline.

**Body side.** `Body.wear(elytra, CHEST)` before launch and back after; `Pose.gliding`, motion vector; the existing
controls (`jump`, `pitch_delta`, `yaw_delta`, `use_pulse`, `hotbar_slot`) drive the glide; `tryToStartFallFlying`
on the server side when the motor asks for a glide start (the client sends this as a packet; the bot calls it
directly, the same rule checks apply).

**Tests.** Sim (`GlideMotorTest` over `PlayerPhysics` glide): a 500-block flight over flat land lands within 2
blocks of the planned cell, using the planned rocket count ±1; a mountain on the line raises cruise height; rockets
run out mid-flight → glides to the nearest landing cell, `needs_replan`; elytra at 30 uses on a 60-use flight → the
flight is not planned. `NavigatorTest`: 40 blocks → walk; 600 blocks across an ocean → flight; reserved rockets →
walk. **Live:** play server, a 1,000-block flight with 16 rockets, 5 runs: 5 landings at the goal ±4 blocks, no
damage taken, elytra and rockets counted against the plan; a flight with a hostile posted as a NOW stop mid-air:
the body lands, then defends.

**Risks.** The largest slice and the most dangerous: a bad landing kills. Chunks not loaded at cruise height
(server view distance) make the line unknown; flights are bounded to the known map plus margin. Phantoms at night
attack gliders: night flights are priced up. Two bodies flying together must not collide (crowd spacing at
launch).

### 3.7 Advanced movement

These are route-planner edges, each an item or a technique a player uses to move better. All priced; none a switch.

| Move | A player does it when | Mechanics | Where | Live check |
|---|---|---|---|---|
| **Sprint-jump gap of 3** (now max 2, `RoutePlanner.withGaps`) | a 3-wide gap is shorter than the way round | sprint jump reaches ~4 blocks flat in vanilla; check in `PlayerPhysics` | `RoutePlanner` gap edge, `GapMotor` | 10 runs over a 3-gap course, 10 crossings, no falls |
| **Water-bucket clutch** | a long drop (cliff, ravine) beats the stairs down; not in the Nether | water placed on the landing cell 1–3 ticks before impact cancels fall damage; picked back up | `RoutePlanner` `CLUTCH` drop edge priced below `FallDamage`; `StepMotor` executes; extends the fall-damage-aware descent rule | 10 drops of 20 blocks, no damage, bucket back each time |
| **Wind-charge jump** | a wall or ledge, no blocks to spare or no time | §3.3 | `WIND_JUMP` edge | §3.3 |
| **Riptide launch** | rain or water | §3.4 | `RIPTIDE` edge | §3.4 |
| **Ender pearl** | escape a crowd, cross a gap, reach a ledge fast | pearl lands where thrown (landing damage unverified) | `PEARL` edge (travel), `Guard` `ESCAPE` option | an escape from 5 zombies ends with health above the floor 10/10 |
| **Strafe and sprint-reset** | dodging arrows from a skeleton; knockback combos on a player | sidestep at the archer's draw; stop sprint after a knockback hit to sprint-hit again (the reset is unverified) | `BodyEntity` snipe/melee styles, `FightLogic` | bow-cell re-measure (§4 G4) shows fewer arrows taken |

### 3.8 Crazier combat

All are real player techniques. Each comes after the abilities it is built from and is chosen by price only.

- **Elytra dive smash.** Rocket up 20–30 blocks above the target, take the elytra off mid-air (swap to the
  chestplate: smash needs `!isFallFlying`), fall onto the target with the mace: fall 25 → 22 + 17 = 39 damage
  (+12.5 with Density V). The hit forgives the fall; a miss is lethal, so the decider takes it only with a cushion
  held (water bucket, wind charge, or elytra back on and a rocket). Needs 3.2, 3.3 and 3.6.
- **Wind Burst chain.** A Wind Burst mace bounces the body up after each smash; a group under the body is smashed
  again and again without landing (§1). Needs 3.2.
- **Push into the void or lava.** In a void arena, a wind charge or a knockback hit at the edge ends a fight at
  once. Needs 3.3 and the `Scene` hazard map.
- **Axe, then mace.** Against a shielded player: the axe disables the shield for 100 ticks (COMBAT_MECHANICS §8),
  then swap to the mace for a jump or wind smash in the window. Needs 3.2 and PvP health in `arena_status`.
- **Crossbow with firework rockets.** Explosive bolts, Multishot against a group. `Weapons` has no crossbow at all
  today: a weapon port of its own first.
- **Not now:** end crystals, TNT, lava buckets on mobs. Real, but they wreck terrain round builds and teammates; an
  arena-only design can take them later.

Every technique here is for mobs **and** players: PvP arenas and open-world PvP alike (Marc, Dec 18).

### 3.9 Chains: one move's exit is the next move's entry (Marc, Dec 18)

The goal is to push the bots' combat and movement as far as a top player goes, not to stop at single moves. A ledge
smash is the floor; a wind-charge jump into a smash, or a rocket climb and dive into a smash, is the target. What
makes a skilled player fast is chaining: each move leaves the body with height or speed the next move spends.

- **Wind-charge jump → mace smash.** Charge at the feet, ride the launch, smash on the way down. No ledge needed: any
  flat fight becomes a smash fight (§3.3 is its first half).
- **Rocket climb → elytra dive → mace smash** (§3.8 dive smash), with the cushion rule for a miss.
- **Travel momentum.** Spear charge (Lunge) for a burst forward, an ender pearl thrown ahead to carry the body
  forward, a wind charge for lift, then open the elytra from that height and speed and rocket on. Chained, these
  beat walking and plain flight on time, and they are also the gap-closer and the escape in a fight.
- **Wind Burst chains, Riptide into a smash, pearl behind a target then a crit**: any pair whose exit state fits the
  next entry state is a candidate.

What this asks of the design:
- **Motion state, not just cells.** Moves are edges between states that carry velocity, height above ground,
  airborne/gliding and item cooldowns, so a planner can see that a wind jump's apex is a smash's start or a glide's
  launch. `PlayerPhysics` grows glide, explosion knockback and projectile carry (risk "Sim fidelity", §6) because the
  chains are only plannable if the sim reproduces each move's exit state.
- **One chain planner for travel and fight.** The same move set serves the route planner (cost = time and risk) and
  the fight decider (cost = time to kill and damage taken); a chain is picked by price against the plain moves, never
  by a flag.
- **Measured exits.** Each single-move slice commits a measured table of its exit states (launch height and speed,
  pearl carry, lunge distance, glide speed after a launch); the chain slices plan against those tables.
- **Acceptance by time and outcome.** A chain slice passes when it beats the best single-move plan on the same course
  or fight (time to arrive, time to kill, damage taken) over 10 trials, against mobs and in an arena round against a
  player-driven opponent.

## 4. Tuning gaps to close before the new abilities

From the code and the docs, in order:

- **G1. Enchantments on `Inventory.Stack`** (`#100`, FIX_PARITY_MATRIX A9; `GuardLayer` javadoc "the loyal-trident
  flag is always false"). Every ability above reads enchantments; so should today's damage estimates
  (Sharpness/Smite/Bane in `Weapons.hit`, Protection and Feather Falling in `FallDamage.Body`). Slice 0.
- **G2. One avoid list.** `FightLogic.avoidType` knows only creeper and warden (`FightLogic.java:79`) while
  `Profiles` never engages warden, guardian, elder guardian, ender dragon and wither (COMBAT_PORT_PLAN risk 7, still
  so). The fight op's "nearest fightable" can pick a guardian once its target dies. The fight order carries the
  avoid set from `Profiles` (one copy).
- **G3. Enchant- and armor-aware kill times.** `Tactics.killTicks` uses base damage; with a mace (Density, Breach)
  and armored targets (players, armored zombies) the ranking is wrong. `Weapons.hit(weapon, enchantments,
  targetArmor)`.
- **G4. Live checks never run or not re-measured.** The bow cells after the archer-threat fix (6/10 vs three
  skeletons, 7/10 vs three zombies, 5/10 vs two zombies and a skeleton: COMPANION_COMBAT_PLAN §13, "not yet
  re-measured"); the ravager behind a shield; the trident throw (after G1); the raid ladder; the lone spear against
  a group (11/40; kite tactic open). Each failure is diagnosed from its fight report before any change.
- **G5. Fight-op geometry caps.** `FightLogic.MAX_DROP = 3`, `MAX_DY = 6` and `STEP_OFFSETS` are fixed. A smash
  needs drops priced by `FallDamage`; a target 7 blocks below a smash perch is the point, not out of range.
- **G6. The guard onto the agenda** (body agenda slice 4). The guard still holds the agenda through
  `JobHub.guardHolds`/`guardReleases`. Flight and other airborne actions need C4, which is a rule of the stop model:
  slice 4 lands before the elytra slice.
- **G7. Unverified mechanics in COMBAT_MECHANICS** "Unverified / caveats": the sprint reset (strafe and combo
  play), the bot's `handleClientTickEnd` zeroing known movement (charge and sweep). Read them in bytecode when the
  slice that needs them starts.

## 5. Slice order (one merge per slice, each green, branch per slice off `origin/main`)

| # | Slice | Acceptance (offline + live) |
|---|---|---|
| 0 | **Enchantments + Loyalty trident** (G1, #100) | `InventoryTest`, `TacticsTest` loyal throw, `AttackJobTest`/`GuardLayerTest` real flag; live trident vs skeleton 10 trials ≥ 9 killed, shots > 0, trident back each time |
| 1 | **Tuning: one avoid list, enchant-aware damage, re-measure** (G2, G3, G4) | `FightLogicTest` guardian never picked; `WeaponsTest` Sharpness/Smite; live: the §13 bow and group cells re-run (10 each) with the fight reports filed; shield vs ravager 10 trials |
| 2+3 | **Mace opener on a wind-charge launch, then switch** (3.2 as decided, 3.3 lift; push and Wind Burst follow in 3b). One slice: the strike-in-fall core with the perch search removed, plus the measured wind lift | wind self-launch heights measured on play and committed; `WeaponsTest` smash table; `TacticsTest`: mace + charges on flat → `SMASH` lift `WIND` then the sword/axe finisher, no charges → no smash, never a walk to a ledge; `SmashLogicTest`, sim flat wind-smash kill; live flat mace + sword/axe + 8 charges vs zombie and vindicator ≥ 9/10, one smash then the finisher, no fall damage on hits; mace added to kits |
| 3b | **Wind charges: push and Wind Burst** (3.3) | `WindPushTest`; live creeper push 0 near blasts. Done December 21 |
| 4 | **Movement edges: wind jump, 3-gap, water clutch** (3.7) | `RoutePlannerTest` + goldens for each edge, `PlayerPhysics` sims; live courses (6-high cliff with no block placed, 3-gap 10/10, 20-block clutch 10/10) and the full Q-battery unchanged |
| 5 | **Riptide** (3.4) | `TacticsTest`, `RoutePlannerTest` with `Sky`; live rain pond fight ≥ 9/10, river leg ≥ 3× the swim |
| 6 | **Channeling** (3.5) | `TacticsTest` refusals; live storm 10 zombies, no conversions, body never burns |
| 7 | **Guard as a NOW stop** (body agenda slice 4, G6) plus the C4 airborne rule | agenda slice 4 tests and "a NOW stop posted mid-fall starts on landing" |
| 8 | **Elytra travel** (3.6) | `GlideMotorTest` sims, `NavigatorTest` walk vs fly; live 1,000-block flights 5/5 landed ±4, NOW stop mid-air lands first |
| 9 | **Elytra in combat: escape, dive smash; ender pearl; Wind Burst chain** (3.8, 3.7 pearl) | `TacticsTest` cushion rule; live dive smash vs vindicator 10 trials ≥ 8 killed and 0 deaths |
| 10 | **Crossbow, axe-then-mace vs shield, void push** (3.8) | per technique: unit plus an arena PvP round |
| 11 | **Chains** (3.9): motion-state edges, wind jump → smash, momentum travel (lunge, pearl, charge, glide launch), then any pair the exit tables allow | `PlayerPhysics` exit-state sims per move; chain beats the best single-move plan on the same course or fight over 10 trials, vs mobs and in an arena round vs a player |

Why this order: slice 0 unblocks every enchanted item and fixes a known gap; slice 1 makes the base fight trustworthy
before new styles are compared against it; the mace (2, 3) is the largest gain per line of code (a one-hit kill on
most mobs) and needs nothing from navigation; movement edges (4, 5) reuse the item mechanics just measured; elytra
waits for the stop model (7) because an airborne body must not be preempted.

## 6. Risks across the phase

- **Survivability is the price of every height technique.** A wrong `FallDamage` input (armor, Feather Falling,
  effects) kills a body. G1 feeds those inputs; the fight report logs `fall_taken` on every smash.
- **Measured before modelled.** Wind charge heights, Riptide reach and glide drag are not read from bytecode yet;
  each slice measures first, then builds against the table (the route taken for crits and the spear charge).
- **Sim fidelity.** `PlayerPhysics` has no glide, no explosion knockback and no weather. Offline acceptance for
  slices 3, 5 and 8 depends on porting those pieces; until then the live check carries more weight.
- **Bystanders.** Smash knockback (3.5), wind bursts, lightning and pushed mobs hit teammates and players: every
  technique checks the box it affects for allies, protected cells and passive mobs first.
- **Stop model load.** C4 adds airborne phases to the list of non-breaks; a stop pending through a long flight is
  starved unless the motor lands promptly. `stop_starved` (agenda D10) makes it loud.

## 7. Open questions for Marc

1. *Settled by the standing rules:* a body holding an elytra and rockets flies on its own when the planner prices it
   cheaper than walking, as a player would (abilities always on).
2. *Answered by Marc (Dec 18):* the elytra dive smash, void pushes and every other technique are for mobs and for
   players, in PvP arenas and open-world PvP. Push the combat as far as it goes: chains (§3.9) over single moves.
3. *Settled by the standing rules:* staging weather for trials (`/weather rain`, `/weather thunder`) is lab setup, like
   spawning mobs or the operator's `/give`; play itself never changes the weather.
