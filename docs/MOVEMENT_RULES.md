# Movement rules: the input stage and on-foot formulas

Purpose: one place for the numbers a body's movement follows, so on-foot results can be predicted before they are measured. Issue #118 (slice 3c). Code: `InputStage` (mcb-core/base), `PlayerPhysics` (mcb-core/sim).

## Bot versus real player

Past the input stage a body moves by the same server code as a player (`LivingEntity.travel`). A body has no client, so the client's input stage (`LocalPlayer.modifyInput` and the sprint rules of `aiStep`) was missing. `InputStage` is that stage, shared by the mod's `CarpetBodyAdapter.controls` and the simulator.

| Rule | Value | Before |
|---|---|---|
| Key press scale | x0.98 once. The server scales a body's keys by 0.98 again (`LivingEntity.applyInput`, which a client player never reaches with its own keys), so `InputStage.beforeServerScale` feeds the pack the stage result divided by 0.98 | Carpet sent 1.0; the first fix fed the result straight in and walked 0.98 too slow (found by the script replay) |
| Using an item (eat, draw bow, block), not riding | keys x0.2, or the item's own `UseEffects` speed: a spear held out keeps the keys whole | no slowdown |
| Sneaking or crawling | keys x `sneaking_speed` (0.3) | crawling not slowed |
| Pose fit | after each tick: standing 1.8 / crouching 1.5 / crawling 0.6 box (eye 1.62 / 1.27 / 0.4); a pose whose box does not fit drops to crouching, then to crawling | n/a |
| Swift Sneak (leggings) | `sneaking_speed` = clamp(0.3 + 0.15 per level, 0, 1); levels 1 to 3 give 0.45, 0.6, 0.75 | no effect |
| Diagonal | the scaled keys keep their size (a partial press stays partial); the length is capped at the unit square's edge in that direction, sqrt(1 + (min/max)^2) | a sneaking diagonal was cut per axis |
| Sneaking in water | vy -0.04 per tick extra (`goDownInWater`) | no extra sink |
| Sprint start | sprint wanted, forward press >= 0.8 after all scaling, food > 6 (riders exempt), not using an item that slows (a spear does not, `UseEffects`), not blind, not gliding, not sneaking or crawling (a sneak or glide only blocks the start above the water), not wading (read from LocalPlayer 26.3: `isSprintingPossible`, `canStartSprinting`, `shouldStopRunSprinting`) | held regardless |
| Sprint stop | press < 0.8, food <= 6, head-on wall hit (not a minor collision), in water without the eyes under (both as the last tick saw them), using an item that slows | kept sprinting |
| Jump key | a held jump stays down in the air, in water or lava and on a ladder or vine, so a body that reaches a ladder mid-air climbs it on that tick (`InputStage.holdsJump`) | the bot let go in mid air |

Because of the 0.8 rule a sneaking body (0.294) cannot sprint, and Swift Sneak III (0.735) still cannot.

## On-foot formulas (as simulated, vanilla per tick)

- Ground: acceleration along the look is 0.1 walking, 0.13 sprinting, times the move vector; then velocity *= 0.6 * 0.91 (0.91 in the air, block slipperiness replaces the 0.6).
- Air acceleration: 0.02 walking, 0.025999999 sprinting.
- Jump: vy = 0.42 (max with current); sprint jump adds 0.2 along the look; jump delay 10 ticks.
- Gravity: vy = (vy - 0.08) * 0.98.
- Ladder, vine, scaffolding: horizontal and downward speed clamped to 0.15, climb 0.2, sneak holds on (not on scaffolding).
- A swimming body (a sprint begun with the eyes under water) keeps its sprint to the surface and into a wall; a runner that wades or hits a wall stops (`shouldStopSwimSprinting`).
- Water: swim acceleration 0.02, drag 0.8 (0.9 sprinting), sink 0.08/16, swim up +0.04, bank hop 0.3 while jump is held or the body swims (26.4).
- Fall damage: `FallDamage` (distance - 3, armor, Feather Falling, Resistance, blocks that cancel or reduce).

## Block effects (`BlockEffects`, called from `PlayerPhysics`)

Numbers read from the 26.4.1 game code. The block is the one at y - 0.500001 under the feet, except where noted.

- Slipperiness replaces 0.6: ice, packed ice, frosted ice 0.98, blue ice 0.989, slime 0.8. Ground grip is `slip * 0.91`; above 0.6 the push is `speed * 0.21600002 / grip^3` (`getFrictionInfluencedSpeed`), so ice gives less push and keeps speed. Air keeps the momentum it left the ice with.
- Speed factor (multiplies vx and vz after the move): soul sand 0.4, honey 0.4. Checked at the feet cell, and at the block below when the body is not in water and the feet cell has no factor. Soul Speed on soul sand or soul soil removes the slowdown and adds `0.0405 + 0.0105 * (level - 1)` to the movement speed (sprint scales it like any speed).
- Jump factor: honey 0.5 (feet cell, else the block below).
- Slime: a body that is not sneaking and lands falling faster than gravity bounces back with `(ratio * 0.08 - wanted) * (1 + ratio * (0.98 - 1))`, where `ratio = moved / wanted`; landing on slime takes no fall damage. Stepping on slime while grounded slows by `0.4 + |vy| * 0.2` when `|vy| < 0.1`.
- Honey wall slide: a body touching a honey block's side (collision box 14 x 15 x 14 pixels, in `VanillaShapes`), not grounded, falling faster than 0.08 per tick: vx and vz scale by `-0.05 / vy` when `vy < -0.13`, then `vy = (-0.05 - 0.08) * 0.98`, fall distance reset.
- Flowing water pushes by the flow vector times 0.014 per overlapped cell (`current`); a bubble column per overlapped cell: dragging down `vy = max(-0.3, vy - 0.03)` (top cell `max(-0.9, ..)`), pushing up `min(0.7, vy + 0.06)` (top cell `min(1.8, vy + 0.1)`), fall distance reset.
- Restitution: slime 1, beds and shelf mushrooms 0.75; a sneaking body does not bounce.
- Sweet berry bush: holds the body by (0.8, 0.75, 0.8), like a cobweb. Its damage is not simulated.
- Lava: its own travel rules, lava jumping, flow push (added to the water's) and a fall halved at the end of every tick in it (`PlayerPhysics`).
- The sim's forward key is scaled by 0.98 in `InputStage` before any of these apply.

## Potion and enchantment effects (`PotionEffects`, read from the 26.4.1 game code)

Set through `PlayerPhysics.potions()`; amplifier 0 is level I. Every effect is off by default.

- Speed `a`: walk-speed attribute modifier `+0.2 (a+1)`, Slowness `a`: `-0.15 (a+1)`, both multiplicative (`ADD_MULTIPLIED_TOTAL`), so the walk factor is `max(0, (1 + 0.2(s+1)) * (1 - 0.15(w+1)))`; Slowness VII or higher stands still. It scales the ground acceleration only (the air acceleration is not an attribute).
- Jump Boost `a`: jump power is `0.42 * blockJumpFactor + 0.1 (a+1)`, the boost added after the block factor. (Its +1 safe fall distance per level is `FallDamage.Body.safeFall`, set by `withSafeFall`.)
- Slow Falling: while `vy <= 0` gravity is `min(0.08, 0.01)`; the fall distance resets each tick before the move, so it holds that tick's drop alone.
- Levitation `a`: after the move `vy' = (vy + (0.05 (a+1) - vy) * 0.2) * 0.98`, instead of gravity, in air only; the fall distance resets as for Slow Falling. It wins over Slow Falling.
- Depth Strider `n` (1 to 3): water movement efficiency `e = n/3`, halved when not on the ground. Water drag becomes `drag + (0.546 - drag) e` and the swim acceleration `0.02 + (walkSpeed - 0.02) e`, where `walkSpeed` is 0.1 (0.13 sprinting) times the Speed/Slowness factor.
- Dolphin's Grace: water drag is fixed at 0.96 (after Depth Strider's blend). The vertical water drag (0.8) is untouched by both.
- Blindness: a sprint cannot start and a running one stops. Resistance only reduces damage.

## Gliding, rockets and Riptide (`Gliding`, read from the 26.4.1 game code)

All trig uses the game's float sine table (`Mth.sin(d) = SIN[(long)(d*10430.378350470453 + 0.5) & 65535]`, mirrored for a negative angle; cos takes the angle's size and adds 16384). Look vector: `(sin(-yaw)*cos(pitch), -sin(pitch), cos(-yaw)*cos(pitch))`, positive pitch looking down, yaw 0 along +z. `PlayerPhysics.pitch(deg)` sets the pitch (no `Controls` field).

- **Start:** a jump press (rising edge) in the air with an elytra worn, not on the ground, not in water, not climbing. The flight ends on the ground or a ladder; in water the swim rules run and the flight resumes after. `equipElytra`, `stop`. Pose `FALL_FLYING`. Durability is not simulated.
- **Per tick** (`updateFallFlyingMovement`; `moveH` = horizontal speed on entry, `lookH` = horizontal look length, `c = cos(pitch)^2`, the exact cosine, not the sine table):
  `y += 0.08 * (-1 + 0.75c)`; if `y < 0`: `f = -0.1*y*c`, move `(look.x*f/lookH, f, look.z*f/lookH)`; if pitch up: `f = moveH * -sin(pitch) * 0.04`, move `(-look.x*f/lookH, 3.2f, -look.z*f/lookH)`; then each horizontal axis `+= (look/lookH*moveH - axis) * 0.1`; finally `* (0.99, 0.98, 0.99)`.
- **Wall:** after the move, `damage = (speedBefore - speedAfter) * 10 - 3`; hurts only when positive (a bump at 0.25 is free, a wall at 1.0 costs 7).
- **Fall:** while the vertical speed is above -0.5 the fall counts at most 1 block (`checkFallDistanceAccumulation`), so a shallow glide lands free and a steep dive hurts by `FallDamage`.
- **Rocket** (`rocket(lifetime)`, `rocketLifetime = 10*(flight+1) + rand(0..5) + rand(0..6)`): every tick of its life, each axis `+= look*0.1 + (look*1.5 - axis)*0.5`, before the glide step. Needs a flight.
- **Riptide** (`riptide(level)`): needs water at the body; impulse `0.75*(1+level)` (1.5, 2.25, 3.0) along the look; a grounded body is first lifted 1.1999999284744263; a 20-tick `SPIN_ATTACK` pose that a horizontal collision ends at once. Normal travel applies while spinning.

## Pushes from outside: knockback, explosions, wind bursts

Code: `Impulses` (mcb-core/sim), a hook of `PlayerPhysics`. Pushes are queued when they happen and applied in order at the start of the next tick. Numbers read from the 26.4.1 game code (`LivingEntity.knockback`, `ServerExplosion.hurtEntities` and `getSeenPercent`, `AbstractWindCharge`, `ServerPlayer.onExplosionHit`).

- **Hit knockback** (`knockback(strength, dx, dz, resistance)`, vanilla hit strength 0.4): strength *= 1 - KNOCKBACK_RESISTANCE; nothing happens when that is <= 0 (checked before any halving). Direction = (dx, dz) normalised, pointing from the body to the attacker. vx = vx/2 - dirX * strength, vz likewise; on the ground vy = min(0.4, vy/2 + strength), in the air vy is kept. A zero direction picks a random one in the game; the simulator uses +x.
- **Explosion** (`explosion(cx, cy, cz, radius, multiplier, resistance)`): reach is 2 * radius, `dist = |feet - centre| / reach`, nothing when dist > 1. Direction = (eye position - centre) normalised. Push = (1 - dist) * seen * multiplier * (1 - EXPLOSION_KNOCKBACK_RESISTANCE), added to the velocity (the player receives it in `ClientboundExplodePacket.playerKnockback` and adds it).
- **Seen share** (`Impulses.seen`): a grid across the body's box, step 1 / (2 * size + 1) on each axis, offset (1 - floor(1/step) * step) / 2 on x and z; a ray from each grid point to the centre counts when no solid shape stops it. Result = clear rays / all rays. A wall between centre and body gives 0.
- **Wind charge burst** (`windBurst(cx, cy, cz)`): radius 1.2, multiplier 1.22, no damage to entities. A body inside its reach also has its fall forgiven above the point it was at (`setIgnoreFallDamageFromCurrentImpulse`, set only for wind-charge causes; a plain TNT blast does not), which the simulator models with `launchedFrom` (the same counting as `launch`).
- Not modelled: the Breeze's wind charge, a creative-flight body (multiplier 0), shields, the random direction of a zero-vector hit.

## Spear lunge, mace smash and ender pearls

- **Lunge** (`Impulses.lunge`): a spear jab pushes `0.458` per level along the level part of the look. Nothing for a body that is gliding, in water or under 7 food.
- **Mace smash** (`Impulses.smash`): after more than 1.5 blocks of fall the blow stops the fall (vy = 0.01) and forgives the distance above where it landed.
- **Ender pearl** (`EnderPearls`): gravity 0.03, drag 0.99, and 0.8 from the step after the pearl ends one in water. The thrower is moved to where it hits and takes 5 damage.
- **A move cut to almost nothing** (`Mover.moveByVelocity`, `Entity.move`): when a collision leaves less than 1e-7 squared of movement, the body stays put but still counts as landed.

## Powder snow and freezing (`PowderSnow`, read from the 26.4.1 game code)

- **Stuck** (`PowderSnowBlock.entityInside`): a body whose box overlaps a powder snow cell (`PhysicsWorld.overlaps`, the box shrunk by 1e-5 like `checkInsideBlocks`) is stuck: the next move is scaled by (0.9, 1.5, 0.9), then the whole velocity is zeroed, and its fall distance is reset (no fall damage in powder snow).
- **Collision shape** (`getCollisionShape`): fall distance above 2.5 gives a 0.9 high box (the body sinks in); otherwise a body in leather boots, with its feet above the cell and not descending (sneaking), gets the full block as a floor; everything else gets no collision.
- **Climbing out**: after the move, a horizontal collision or a jump while stuck sets vy = 0.2 only for a body that can walk on powder snow (leather boots); a bare body just sinks (recording `powder-snow-out`). A body placed inside powder snow is stuck on its first move. Powder snow has no ladder hold: vanilla clamps the slide only for the CLIMBABLE tag, so a fast fall enters it at full speed (live recording, `PowderSnowTest.powderSnowDoesNotCapTheFallSpeedLikeALadder`).
- **Freezing** (`LivingEntity.aiStep`): `ticksFrozen` +1 a tick inside (cap 140), -2 outside. Measured live (80 ticks, exact replay): a tick in which the body's box overlaps more powder snow cells than the tick before, while already inside, counts +2 (`PhysicsWorld.count`, `PowderSnow.end`); the entry tick counts +1; 1 damage every 40 ticks (by tick count) at the cap; speed factor 1 - 0.5 * percentFrozen. `canFreeze` is false for any leather armour piece and for spectators (`freezeImmune`).
- Live check (2026-12-21): `powder-snow-bare` and `powder-snow-boots` (`record-move.py --start 998 80 988`) replay with 0 diffs. The script header carries `gear` (leather boots, starting freeze ticks) and each row `frozen`, so a replay starts from the same gear and compares the freeze counter.
- Planner: `PowderSnowFloor` rewrites powder snow cells to a full cube for a body in leather boots (a floor); a body already inside powder snow reads the cells as open, so it plans a way out; other bodies keep the blanket hazard. `Frost` on the body's `Condition` carries freeze ticks, boots, armour and whether it is inside.

## Not simulated yet

Elytra durability, sweet berry damage, the Breeze's wind charge, shields against knockback and the random direction of a zero-vector hit. Every other rule in this file has a live recording in `tests/data/moves` that `MoveReplayTest` replays exactly; see [MOVEMENT_RECORDINGS.md](MOVEMENT_RECORDINGS.md) for the list and [MOVEMENT_MEASUREMENTS.md](MOVEMENT_MEASUREMENTS.md) for the measured speeds.

## One script format (built)

One JSON-lines file per move (`MoveScript`, mcb-core/base, format `mcb-move-script` v1): a header (game and Java version, seed, start state, world fills, note) then one row per tick holding the held controls (forward, strafe, turn, jump, sprint, sneak, use) and the observed state after the tick (pos, velocity, onGround, pose, sprinting).

- Live recorder: `MoveRecorder` (mcb-body), op `move_record` (listed in `BODY_OPS`), written from `CarpetBodyAdapter.controls` in preTick and sampled in postTick. Driver: `uv run --locked python scripts/record-move.py` records walk, sprint, sneak, back, jump, sprint-jump, turn and stand-jump from a homed, cleared stone floor (`results/moves/<stamp>/<scenario>.jsonl`).
- Replay: `./mcb-core/gradlew -p mcb-core :sim:replay --args="<file> <posTol> <velTol>"` replays the control columns through `PlayerPhysics` (`MoveReplay`) and prints every differing tick plus `REPLAY ... diffs=.. first=..`. The simulator can also record a script itself; the round trip (sim records, sim replays) is a unit test with zero diffs.
- Since then the format carries scene setup (blocks, worn items, effects and their ticks), strafe, pitch, item use and item actions. The scenes are in `scripts/move_scenarios*.py`.

First live replay found the key scale applied twice (every moving script 0.98x the simulated acceleration; stand-jump already exact). After the fix all eight scripts replay at 0.001 tolerance with zero diffs (max position error 3e-4 on the turn script, 4e-6 elsewhere).

## Verification status

`InputStageTest` and the mcb-core base and sim suites pass; the mod builds and installs. Scripted live check (above): walk, sprint, sneak, back, jump, sprint-jump, turn and stand-jump replay with zero diffs. Earlier live check on the Carpet body (flat lab world, measured per-tick horizontal speed, taken before the key scale was fed once, so walk read 0.1154 where the vanilla 0.1178 is now recorded): sprint x1.30, sneak x0.300, sneak diagonal x1.414 of sneak forward, eating (`use_hold`) x0.201 of walk, food 6 does not sprint while food 7 does, a sprint into a wall stops every second tick (the held key restarts it), and sneaking in water sinks at about -0.12 per tick against -0.058 idle. Swift Sneak, bow draw, blocking slowdown and crawling were recorded later (Dec 22) and replay exactly.

## Block-only recordings (Dec 21)

Live-recorded on 26.4.1 and replayed at 0.001 with 0 diffs (`tests/data/moves/*.jsonl`, run by `MoveReplayTest`). Root causes found:

- Ground push on slippery blocks: `Entity.getFrictionInfluencedSpeed` scales by `0.21600002 / blockFriction^3` using the block's own friction (ice 0.98, slime 0.8), not friction times the air factor 0.91. Normal blocks (0.6) keep the plain speed.
- Jump delay resets on landing: a body that lands has `jumpDelay` 0, so a held jump fires on the first grounded tick.
- Cobweb: `makeStuckInBlock` (0.25, 0.05, 0.25), velocity zeroed after the move; the fall before the tick is forgiven.
- Sprint and swim in water: wading cancels the sprint; swimming starts on the tick the eye is under the surface and the feet's block is water (26.4; two ticks later in 26.3). A swimming body eases its vertical speed toward the look direction.
- Bank exit: the hop out of water needs the lifted box to touch no liquid cell at all (`Level.containsAnyLiquid`), not merely less than a waterline of depth.
- Falls: recorded with the pit floor kept (`--down 24`); fall-20 is lethal and is not kept as a recording.
