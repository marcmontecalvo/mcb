# Movement rules: the input stage and on-foot formulas

Purpose: one place for the numbers a body's movement follows, so on-foot results can be predicted before they are measured. Issue #118 (slice 3c). Code: `InputStage` (mcb-core/base), `PlayerPhysics` (mcb-core/sim).

## Bot versus real player

Past the input stage a body moves by the same server code as a player (`LivingEntity.travel`). A body has no client, so the client's input stage (`LocalPlayer.modifyInput` and the sprint rules of `aiStep`) was missing. `InputStage` is that stage, shared by the mod's `CarpetBodyAdapter.controls` and the simulator.

| Rule | Value | Before |
|---|---|---|
| Key press scale | x0.98 | Carpet sent 1.0 |
| Using an item (eat, draw bow, block), not riding | keys x0.2 | no slowdown |
| Sneaking or crawling | keys x `sneaking_speed` (0.3) | crawling not slowed |
| Swift Sneak (leggings) | `sneaking_speed` = clamp(0.3 + 0.15 per level, 0, 1); levels 1 to 3 give 0.45, 0.6, 0.75 | no effect |
| Diagonal | keys form a unit vector, then the vector may stretch to the unit square: length x sqrt(1 + (min/max)^2), capped at 1 | a sneaking diagonal was cut per axis |
| Sneaking in water | vy -0.04 per tick extra (`goDownInWater`) | no extra sink |
| Sprint start | sprint wanted, forward press >= 0.8 after all scaling, food > 6 (riders exempt), not using an item, not blind, not gliding, not sneaking or crawling, not wading | held regardless |
| Sprint stop | press < 0.8, food <= 6, head-on wall hit (not a minor collision), in water without the eyes under, using an item | kept sprinting |

Because of the 0.8 rule a sneaking body (0.294) cannot sprint, and Swift Sneak III (0.735) still cannot.

## On-foot formulas (as simulated, vanilla per tick)

- Ground acceleration: walk 0.1, sprint 0.13, times the move vector, times (0.6 / friction)^3 is folded into the slipperiness model: velocity *= 0.6 * 0.91 on ground, 0.91 in air.
- Air acceleration: 0.02 walking, 0.025999999 sprinting.
- Jump: vy = 0.42 (max with current); sprint jump adds 0.2 along the look; jump delay 10 ticks.
- Gravity: vy = (vy - 0.08) * 0.98.
- Ladder, vine, scaffolding: horizontal and downward speed clamped to 0.15, climb 0.2, sneak holds on (not on scaffolding).
- Water: swim acceleration 0.02, drag 0.8 (0.9 sprinting), sink 0.08/16, swim up +0.04, bank hop 0.3.
- Fall damage: `FallDamage` (distance - 3, armor, Feather Falling, Resistance, blocks that cancel or reduce).

## Not simulated yet

Gliding, rockets, Riptide, explosion knockback, ice, slime, honey, soul sand, currents, potion and enchantment effects (Speed, Slowness, Jump Boost, Slow Falling, Depth Strider, Soul Speed). Crawling and item use are inputs to `PlayerPhysics` (`crawling`, `using`, `swiftSneak`, `food`) but nothing sets them from a scenario yet.

## One script format (plan, not built)

One JSON-lines file per move: a header (seed, world cell list or region, start state, Java and game version) then one row per tick holding the held controls (forward, strafe, turn, jump, sprint, sneak, use) and, for a recording, the observed state after the tick (pos, velocity, onGround, pose, sprinting, health). The live recorder writes it from `controls()` plus `observe()`; the simulator replays the control columns and reports the first tick where its state differs beyond a tolerance. A recording replays unchanged against the simulator, so every measured move becomes a regression row.

## Verification status

`InputStageTest` passes (run with a stub harness; no JDK 25 in the authoring container). The Gradle build, the mod compile and live play are not run yet. Numbers marked in the table come from the vanilla client code as remembered and still need a live check against a human player (sneak speed, diagonal, Swift Sneak, eating) before this is called done.
