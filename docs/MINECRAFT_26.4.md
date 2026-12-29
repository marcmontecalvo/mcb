# What Minecraft 26.4 changed for the bots

The lab moved from 26.3 to **26.4.1** on December 29, 2026. Everything here was read from the two games' decompiled server
code and data; what a recording or a live run showed is marked so. Facts not listed here are the same in both versions, so the
26.3 references ([COMBAT_MECHANICS_26.3.md](COMBAT_MECHANICS_26.3.md), [MOB_MOVEMENT_26.3.md](MOB_MOVEMENT_26.3.md)) still hold.

## Pinned versions

| Part | 26.3 | 26.4.1 |
|---|---|---|
| Fabric Loader / installer | 0.19.5 / 1.1.2 | 0.20.1 / 2.0.1 |
| Fabric API | 0.164.0+26.3 | 0.170.1+26.4.1 |
| Carpet | v26.3 (`fabric-carpet-26.3+v260915.jar`) | v26.4.1 (`fabric-carpet-26.4.1+v261219.jar`) |
| Gradle / Loom | 9.6.0 / 1.17.21 | 9.9.4 / 1.20.2 |
| World data / protocol / data pack | 5023 / 777 / 121 | 5141 / 779 / 129 |

A world opened once in 26.4.1 can't be opened in 26.3 again: copy it first. `mclab bootstrap` replaces an older Carpet, Fabric
API and Gradle by itself.

## Movement (in the simulator, checked by replaying the recordings in `tests/data/moves`)

- **Leaving water or lava takes a held jump.** A body pressed against a bank hops out (0.3 up) only while it holds jump or
  swims (`LivingEntity.jumpOutOfFluid`). In 26.3 pressing the bank was enough. `RouteMotor` holds jump while the body floats
  below the bank.
- **A fall is counted after the move.** The tick's drop is added once the blocks the body is in have had their say, so a web,
  ladder, bubble column or honey wall leaves that tick's own drop, not 0. Water in the way forgives everything, as before.
  Lava halves the whole distance at the end of each tick, the tick's own drop included.
- **A ladder or vine forgives a fall later.** The game follows a move one axis at a time, height first, and asks a block once, on
  the first leg on which the box touches it. The fall is forgiven only if the feet's middle enters the block on that leg, so a
  body that drifts into a ladder from the side keeps its fall until the next tick, when it holds on.
- **Lava counts as deep (over 0.4) by where the tick began**, not by where the move ended, so the first tick under slows less.
- **Swimming starts a tick sooner**, on the tick the eyes are under (and the feet's block is water). A sprint ends in water on
  what the last tick saw.
- **Water and lava currents add up**, and a small push on a body all but still is raised to 0.0045 judged on the speed after
  the push.
- **The sine table** takes the nearest entry (it took the one below), so a turned walk differs in the sixth decimal.

## Combat

- Snowballs knock players back, and a shield stops it.
- Explosions don't push a flying creative player.
- Wind charges and fireballs vanish above 30 blocks over the build height.
- A perched ender dragon is immune to whatever the `cannot_hurt_perching_ender_dragon` damage tag lists (arrows, wind charges).
- New effect Freezing: 1.5 damage every 40 ticks once frozen through; leather armour protects. The undead are immune.
- New mob Frostbite: a zombie that walks on powder snow, burns in daylight and does not take offence at a wind charge.

## Blocks and items

- New: icicle, ice crystal, brittle ice (it cracks underfoot), packed ice bricks, snow bricks, calcite sets, chiseled
  soulshale; the ice caves biome.
- Frost Walker freezes only water sources. Snow layers can lie on packed ice; mushrooms stand on any solid top.
- The `flowing_water` and `flowing_lava` fluid ids are gone: a flowing fluid is `water` or `lava` that is no source. The mod
  still tells the planners "flowing" under the old names (`PolicySensor.fluid`).
- Pistons, observers, comparators and hoppers behave the same.

## The bots' own code

- Commands moved to a new Brigadier API (`McbCommand`, `ServerCommand`).
- Buckets read their fluid through `FlowingFluid.getSource()` (`BodyBucket`).
