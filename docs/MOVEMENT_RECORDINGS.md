# Movement recordings: the scenario catalogue

Goal: every way the body moves in vanilla 26.4.1, recorded live tick by tick in the shared script format
(`MoveScript`, docs/MOVEMENT_RULES.md "One script format") and replayed against `PlayerPhysics`
(`MoveReplay`), so the simulator's numbers are measured, not only read from the game code. A mismatch is
fixed in the simulator at its root (the formula or the missing rule), never by widening a tolerance. The
replay is exact (`Tolerance.EXACT`, 1e-9).

## Where things stand (2026-12-22)

Every row below is recorded: 220 live scripts under `tests/data/moves/`, all replayed exactly by
`MoveReplayTest`. The speeds, arcs and distances read off them are in
[MOVEMENT_MEASUREMENTS.md](MOVEMENT_MEASUREMENTS.md). Riding (boats, horses, minecarts) is not in this catalogue.

## What the format has to carry (additive; old scripts still read)

| Need | Field |
|---|---|
| Look pitch (glide, wind charge down, rocket, riptide) | `Start.pitch`, `Held.tilt` (pitch change per tick, like `turn`) |
| Strafe keys | `Held.strafe` (simulator gains strafe) |
| Item use at a tick (wind charge, firework, trident, pearl) | `Held.act` (name of the item action; null for none) |
| Setup the replay must copy (worn items, effects and their remaining ticks, enchantment levels, health) | `Header.setup` |
| Fall damage, glide, water | `Seen.health`, `Seen.fallDistance`, `Seen.inWater`, `Seen.eyeInWater`; poses `FALL_FLYING`, `SPIN_ATTACK` |

## Method

One scenario = one file `results/moves/<stamp>/<id>.jsonl`. The driver homes the body on a cleared stone pad,
lays the scenario's blocks (`kit place`), wears items and applies effects (`kit equip`, `kit effects`), then plays
the controls with `move_record`. Idle ticks bracket every move so the settle is visible. Each scenario is
recorded once, replayed, and, when it replays clean, committed under `tests/data/moves/` as a regression test
(`MoveReplayTest` replays them all). Measurements to read off a script: acceleration (first ticks of velocity
along the look), terminal speed, stopping ticks (to zero), jump apex and tick, landing tick, damage.

## Catalogue

Status: `rec` recorded live and replayed exactly; names in brackets are the files.

### A. On foot, flat stone (no setup)
| id | controls | measures | status |
|---|---|---|---|
| walk, sprint, sneak, back, jump, sprint-jump, turn, stand-jump | batch 0 | speeds, jump arc | rec |
| strafe-left / strafe-right | strafe 1 for 40 | strafe speed (0.98 once, no sprint) | rec |
| diagonal-walk | forward 1 + strafe 1 | length cap sqrt2 rule | rec (strafe-45-walk, -sprint, -sprint-jump, -air-sprint-jump, against strafe-straight-*) |
| sprint-stop | sprint 40 then release | coast ticks to rest (0.546 per tick) | rec |
| walk-stop | walk 40 then release | decel | rec |
| sprint-jump-land-stop | sprint-jump then release in the air | air drag, landing slide | rec (sprint-jump-stop) |
| jump-hold-repeat | jump held 60 ticks | jump delay 10 | rec (jump) |
| head-bump | jump under a ceiling 2 blocks over feet | vy zeroed on contact | rec |
| step-up-1 | walk into a 1 block step (no jump) | blocked; then jump up | rec |
| slab-step / stair-walk | walk up a slab, a stair | step height 0.6 | rec |
| sneak-edge | sneak off a ledge (stays on) vs walk off | edge clamp 0.025 | rec (and walk-off-edge, sneak-stop) |
| crawl | 1.5 high gap (trapdoor or slab ceiling), forward | crawl speed x0.3, pose SWIMMING | rec (crawl, crawl-tunnel, crawl-tunnel-sprint-jump) |
| item-use-walk | hold use while walking (eat) | keys x0.2 | rec (use-eat-walk, -sprint, -jump, use-bow-walk, use-shield-walk) |

### B. Falls and landings (health tracked)
| id | setup | measures | status |
|---|---|---|---|
| fall-3, fall-4, fall-5, fall-10 | drop heights 3, 4, 5, 10 (a 20 block drop kills the body, and a corpse drifts: lethal falls are left out; fall damage belongs with the health columns) onto stone | damage = height - 3 (health delta), fall tick count | rec |
| fall-armor | iron boots / helmet + Feather Falling IV boots, drop 10 | armor and enchant reduction | rec |
| fall-resistance | Resistance II drop 10 | reduction | rec |
| fall-jump-boost | Jump Boost II drop 7 | +2 safe | rec |
| fall-water-1, fall-water-3, fall-water-20 | water 1, 3 deep under a 20 drop | no damage, deceleration in water | rec |
| fall-slime | slime floor, drop 10, sneak and no sneak | bounce velocities, no damage | rec (with and without sneak) |
| fall-hay, fall-honey, fall-cobweb, fall-powder-snow, fall-scaffolding, fall-vine, fall-ladder, fall-berries | each block, drop 8 | damage multiplier or cancel | rec |
| fall-bed | bed (0.5 multiplier, bounce) | damage x0.5 | rec |
| cliff-walk-off | sprint off a 6 block cliff | arc, landing tick, damage | rec (ends before natural regeneration, which the simulator does not model) |

### C. Fluids
| id | setup | measures | status |
|---|---|---|---|
| water-enter-walk | walk off the shore into 3 deep water | entry drag, sink | rec (water-walk-in) |
| water-enter-sprint | sprint into water, keep sprint (swim) | swim pose, speed | rec (water-sprint-in) |
| water-swim-walk / water-swim-sprint | forward in 4 deep water | swim speed 0.02 accel, drag 0.8 / 0.9 | rec |
| water-sink / water-sneak-sink | idle, sneak | sink 0.005 stop, 0.04 per tick | rec (water-sink, water-sneak) |
| water-surface | jump held from the bottom | swim up 0.04, surface tick | rec |
| water-exit-bank | swim into a 1 block bank, forward | bank hop 0.3 | rec (water-bank-jump) |
| water-exit-jump | jump out on a 2 block bank | | rec (and water-wall-too-high) |
| water-eyes-under | sprint under a 2 block ceiling pool | sprint kept | rec |
| shallow-wade | 1 deep water, walk and sprint | wade speed, sprint stops | rec (water-shallow) |
| flowing-water | walk with and against a current 7 long | 0.014 push, drift | rec |
| bubble-up / bubble-down | soul sand and magma columns, 6 high | 0.06 / -0.03 per cell, top cell | rec |
| lava-walk, lava-swim, lava-sink | lava pools 1, 3 and 4 deep | lava travel, lava jump, sink | rec |
| depth-strider-1..3 | boots, swim 20 | efficiency e = n/3 | rec |
| dolphins-grace | effect, swim 20 | drag 0.96 | rec |
| riptide-1..3 | trident in water, rain-free: charge, release along look | impulse 0.75 (1+level), spin | rec |
| riptide-ground | riptide from a pool onto land | lift 1.2 | rec |

### D. Surfaces
| id | setup | measures | status |
|---|---|---|---|
| ice-walk, ice-sprint, ice-stop | ice, packed ice, blue ice floor, walk, sprint, release | slipperiness, push 0.216/grip^3, coast | rec (ice, packed, blue; walk and sprint) |
| ice-jump | sprint-jump from ice, land on stone | air keeps momentum | rec |
| slime-walk | slime floor | speed, landing slow 0.4 + |vy| 0.2 | rec (walk, sprint, jump) |
| soul-sand-walk, soul-sand-sprint | soul sand floor | factor 0.4 | rec (and jump) |
| soul-speed-1..3 | soul sand, boots Soul Speed | no slowdown, +0.0405 per level | rec |
| honey-walk, honey-jump | honey floor | factor 0.4, jump 0.5 | rec (and sprint) |
| honey-wall-slide | sprint into a honey side while falling | -0.05 slide | rec |
| cobweb-walk | through cobweb | stuck multiplier (0.25, 0.05, 0.25) | rec |
| berry-bush-walk | sweet berry bush | stuck (0.8, 0.75, 0.8) | rec |
| powder-snow-bare, powder-snow-boots | walk into a column, bare and in leather boots | stuck, sink, freeze counter | rec |
| powder-snow-out | jump out (bare body) | no climb: a body without leather boots just sinks | rec |
| ladder-up, ladder-down, ladder-sneak, vine-up, scaffolding-up/down | climb, hold with sneak | 0.2 up, 0.15 down | rec |
| trapdoor-ladder | open trapdoor over a ladder | climbable | rec |
| carpet, snow-layers, soul-soil, mud, sand | each floor | speed factors (mud, snow layers 8) | rec (soul-soil, mud, sand walk and sprint; carpet-sprint; snow-layers-walk 8 and -sprint 3) |

### E. Potions and enchantments (each at level I and II; jump and walk on flat stone)
| id | measures | status |
|---|---|---|
| speed-1/2, slowness-1/2/4/7 | walk, sprint accel; jump air accel unchanged | rec |
| jump-boost-1/2/5 | apex per level, fall safe | rec |
| slow-falling | jump arc, 20 drop no damage | rec |
| levitation-1/2 | rise and the 0.2 approach | rec |
| haste, mining fatigue, nausea | no change to movement | rec (*-sprint-jump) |
| blindness-sprint | Blindness, sprint | no sprint | rec |
| swift-sneak-1..3 | sneak speed 0.45, 0.6, 0.75 | rec |
| soul-speed, depth-strider, dolphins-grace | see C, D | rec |
| speed + sprint-jump, jump-boost + sprint-jump | stacked | rec |

### F. Pushes from outside
| id | setup | measures | status |
|---|---|---|---|
| tnt-ground, tnt-air | primed TNT beside, fuse 0 | explosion push, fall forgiveness off | rec |
| windcharge-down-stand | throw a wind charge at the feet, pitch 90 | burst launch (radius 1.2, mult 1.22) | rec |
| windcharge-down-jump | same plus jump the tick of the burst | the combo | rec |
| windcharge-down-sprint-jump | same, sprinting | | rec |
| windcharge-side | throw at a wall 2 away | horizontal push | rec |
| windcharge-fall-forgiveness | launch, then fall 15 | no damage above the launch height | rec |
| hit-knockback | the recorder's `knockback` action, the game's own hit push | vanilla 0.4 | rec (and -resisted) |
| hit-knockback-ice | same on ice | the combo | rec |
| pearl-throw | ender pearl at a wall, a flat floor, a ledge edge, a long arc | teleport, fall damage 5 | recorded (`pearl-wall`, `pearl-floor`, `pearl-ledge`, `pearl-long-arc`). Rule: the pearl spawns at eye-0.1, each tick gravity .03 then drag .99 then a ray along the new velocity; on a hit the thrower is set down at the pearl's position before that step, velocity 0, previous onGround kept for the arrival tick, 5 health lost. From z 988.5 (yaw 0): wall 991.44, floor 989.79, ledge (pitch 5) 992.89 airborne at y 80.96, long arc (pitch -40) 1039.39. Pose is left unchanged when not even the crawling box fits. In water the drag is 0.8 (`pearl-water`) |
| mace-smash | a fall or a wind charge launch, then the blow | the fall stops and is forgiven above the blow | rec (mace-smash-fall, -low, -windcharge) |
| lunge-1..3 | spear jab with Lunge | 0.458 per level along the level look | rec (also -look-down, -sprint-jump, -glide, -water, -hungry) |

### G. Elytra, rockets
| id | setup | measures | status |
|---|---|---|---|
| glide-flat | elytra, jump off a 30 block tower, pitch 0 | per tick speed gain, drag 0.99 | rec (and glide-strafe) |
| glide-dive | pitch +45 | speed up, vy | rec |
| glide-climb | pitch -30 after a dive | the lift 3.2f rule | rec |
| glide-land | glide to the ground | landing damage rules | rec |
| glide-wall | glide into a wall at speed | (speed delta) x10 - 3 damage | rec |
| glide-water | glide into water | swim rules, then resume | rec |
| rocket-flat, rocket-up, rocket-dive | firework flight 1, 2, 3, used mid-glide | boost 0.1 + 1.5 pull per axis | rec |
| rocket-ground | firework used standing | nothing | rec |
| rocket-then-wind-charge | glide, rocket, wind charge | | rec |
| glide-low-* | low glide with a wind charge behind or below, against a rocket | ground-level boost | rec (also glide-windcharge-open) |

### H. Chained combos
| id | chain | status |
|---|---|---|
| windcharge-down + jump (burst and jump together) | rec (windcharge-down-jump) |
| windcharge-down + elytra open at apex + rocket | rec (windcharge-elytra-rocket) |
| sprint-jump into water, keep sprint, exit up a bank | rec (chain-sprint-jump-water-bank, -wall) |
| sprint-jump from ice into soul sand | rec (chain-ice-soul-sand) |
| jump-boost + slime bounce chain | rec (jump-boost-slime) |
| knockback on ice then water | rec (hit-knockback-ice-water) |
| levitation then slow falling when it ends | rec |
| riptide out of water into a glide | rec (riptide-into-glide) |
| soul speed + sprint-jump over soul sand to ice | rec |
| honey slide into water | rec (chain-honey-slide-water) |
| bubble column up into a glide | rec (chain-bubble-glide) |
| fall into water, swim, ladder out | rec (chain-water-ladder-out) |

### I. Effects, fluids, climbing and soft landings

Scenarios in `scripts/move_scenarios_effects.py`, run with `scripts/record-move.py --only <names>`. The simulator already holds a prediction for each.

All 52 are recorded live and replay tick by tick, exactly (the game's float arithmetic included). The last batch found two simulator faults: a body could climb powder snow without leather boots, and (with the earlier batches) could not swim up in lava by holding jump.

The item and chain scenes of sections F to H are in `scripts/move_scenarios_items.py` and `scripts/move_scenarios_chains.py`. They found, in the simulator, the pearl's water drag and the move cut to almost nothing; and in the body itself, a sprint that outlived the water flag and a jump key let go in mid air.

- Potions: speed-1/2, speed-sprint-jump, slowness-1/2/4/7, jump-boost-1/2/5, jump-boost-sprint-jump, jump-boost-slime, slow-falling, levitation-1/2, levitation-then-slow-falling, blindness-sprint.
- Enchantments: swift-sneak-1..3, soul-speed-1..3, soul-speed-jump-to-ice, depth-strider-1..3, dolphins-grace.
- Fluids: lava-walk, lava-swim, lava-sink, bubble-up, bubble-down.
- Climbing: ladder-down, ladder-sneak, vine-up, scaffolding-up, scaffolding-down, trapdoor-ladder, berry-bush-walk.
- Falls: fall-armor, fall-resistance, fall-jump-boost, fall-water-3, fall-slime-sneak, fall-hay, fall-cobweb, fall-powder-snow, fall-scaffolding, fall-vine, fall-berries, fall-bed.

## Order of work

1. Batch 1: format additions (pitch, tilt, act, setup, health, fall distance, water flags), simulator strafe, replay
   reading the setup. Then A (no setup beyond clearing) and B (falls).
2. Batch 2: C and D (blocks laid by `kit place`).
3. Batch 3: E (effects by `kit effects`).
4. Batch 4: F and G (items used by the recorder: wind charge, firework, trident, pearl; attacker summons).
5. Batch 5: H, built from the single moves that already replay clean.

Every batch: record, replay at 0.001, find the mechanism of each diff in the game code, fix the simulator, replay
exact, commit the scripts as regression tests, update `MOVEMENT_RULES.md` (rules) and `IMPLEMENTED.md`.
