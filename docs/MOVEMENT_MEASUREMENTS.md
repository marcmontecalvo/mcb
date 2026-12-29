# Movement measurements

Written by `scripts/movement_tables.py` from the live recordings in
`tests/data/moves`; do not edit by hand. The simulator reproduces every tick of
every recording exactly (`MoveReplayTest`).

Distance and coast are horizontal blocks. Top speed is horizontal blocks per
second. Ticks to 90% counts from the first movement key to 90% of that top speed.
Ticks to stop and coast are measured after the last movement key, and are blank
when the recording ends before the body stops. Rise and drop are blocks above and
below the start. Damage is health points lost, blank where the recording did not
note health. There are 20 ticks in a second.

## Chained moves

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| chain-bubble-glide | 140 | 12.47 | 5.41 | 95 | 89 | 8.99 | 2.03 | 0.39 | 0.0 |
| chain-honey-slide-water | 120 | 4.26 | 5.61 | 3 | 0 | 0 | 0.0 | 8.0 | 0.0 |
| chain-ice-soul-sand | 80 | 10.48 | 9.36 | 12 | 9 | 0.62 | 1.25 | 0.12 | 0.0 |
| chain-sprint-jump-water-bank | 90 | 16.84 | 11.73 | 12 |  |  | 1.25 | 1.65 | 0.0 |
| chain-sprint-jump-water-wall | 90 | 8.2 | 11.14 | 12 | 0 | 0 | 1.25 | 1.65 | 0.0 |
| chain-water-ladder-out | 190 | 24.76 | 5.6 | 75 | 16 | 1.21 | 1.25 | 4.06 | 0.0 |

## Elytra and rockets

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| glide-climb | 155 | 122.42 | 34.18 | 73 |  |  | 0.0 | 42.78 | 0.0 |
| glide-dive | 121 | 70.39 | 22.9 | 46 |  |  | 0.0 | 23.68 | 0.0 |
| glide-flat | 111 | 83.96 | 24.07 | 68 |  |  | 0.0 | 23.45 | 0.0 |
| glide-land | 349 | 442.32 | 32.08 | 166 |  |  | 0.0 | 64.69 | 0.0 |
| glide-low | 91 | 48.74 | 23.32 | 61 |  |  | 0.0 | 18.0 | 0.0 |
| glide-low-2 | 91 | 33.17 | 21.03 | 45 |  |  | 0.0 | 15.0 | 0.0 |
| glide-low-2-behind-45 | 91 | 30.04 | 17.68 | 33 |  |  | 0.0 | 15.0 | 0.0 |
| glide-low-2-behind-60 | 91 | 33.1 | 18.7 | 49 |  |  | 0.0 | 15.0 | 0.0 |
| glide-low-2-chain-60 | 91 | 56.98 | 26.23 | 46 |  |  | 0.0 | 14.63 | 0.0 |
| glide-low-2-skim | 140 | 121.58 | 27.81 | 43 |  |  | 0.0 | 14.52 | 0.0 |
| glide-low-2-windcharge | 91 | 40.95 | 19.79 | 36 |  |  | 0.0 | 15.0 | 0.0 |
| glide-low-2-windcharge-60 | 91 | 32.57 | 17.04 | 32 |  |  | 0.0 | 15.0 | 0.0 |
| glide-low-3 | 91 | 37.87 | 21.91 | 50 |  |  | 0.0 | 16.0 | 0.0 |
| glide-low-3-behind-45 | 91 | 33.19 | 18.7 | 50 |  |  | 0.0 | 16.0 | 0.0 |
| glide-low-3-behind-60 | 91 | 33.48 | 19.08 | 50 |  |  | 0.0 | 16.0 | 0.0 |
| glide-low-3-chain-60 | 91 | 54.12 | 24.35 | 46 |  |  | 0.0 | 15.5 | 0.0 |
| glide-low-3-windcharge | 91 | 35.66 | 21.93 | 47 |  |  | 0.0 | 16.0 | 0.0 |
| glide-low-3-windcharge-60 | 91 | 34.13 | 21.94 | 45 |  |  | 0.0 | 16.0 | 0.0 |
| glide-low-7 | 91 | 59.75 | 24.43 | 72 |  |  | 0.0 | 20.0 | 0.0 |
| glide-low-7-windcharge | 91 | 52.91 | 24.85 | 62 |  |  | 0.0 | 20.0 | 0.0 |
| glide-low-7-windcharge-60 | 91 | 55.34 | 24.78 | 64 |  |  | 0.0 | 20.0 | 0.0 |
| glide-low-rocket | 91 | 87.98 | 33.45 | 37 |  |  | 0.0 | 16.24 | 0.0 |
| glide-low-windcharge | 91 | 41.91 | 23.65 | 53 |  |  | 0.0 | 18.0 | 0.0 |
| glide-low-windcharge-60 | 91 | 43.5 | 23.58 | 54 |  |  | 0.0 | 18.0 | 0.0 |
| glide-strafe | 111 | 83.96 | 24.07 | 68 |  |  | 0.0 | 23.45 | 0.0 |
| glide-wall | 110 | 35.2 | 22.82 | 47 | 0 | 0 | 0.0 | 30.0 | 8.41 |
| glide-water | 249 | 318.12 | 42.33 | 195 |  |  | 0.0 | 81.89 | 0.0 |
| glide-windcharge-open | 107 | 79.16 | 23.82 | 65 |  |  | 0.0 | 22.85 | 0.0 |
| rocket-dive | 116 | 110.6 | 33.79 | 39 |  |  | 17.6 | 22.36 | 0.0 |
| rocket-flat | 107 | 124.23 | 33.45 | 24 |  |  | 0.0 | 15.42 | 0.0 |
| rocket-ground | 41 | 0.0 | 0.0 |  |  |  | 0.0 | 0.0 | 0.0 |
| rocket-then-wind-charge | 108 | 128.58 | 33.45 | 24 |  |  | 0.0 | 16.76 | 0.0 |
| rocket-up | 117 | 89.66 | 27.85 | 34 |  |  | 61.86 | 11.49 | 0.0 |

## Riptide

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| riptide-1 | 61 | 11.38 | 30.0 |  |  |  | 0.21 | 1.04 | 0.0 |
| riptide-2 | 61 | 12.2 | 45.0 |  | 0 | 0 | 0.21 | 1.04 | 0.0 |
| riptide-3 | 61 | 12.2 | 60.0 |  | 0 | 0 | 0.21 | 1.04 | 0.0 |
| riptide-ground | 61 | 1.2 | 24.0 |  | 0 | 0 | 0.0 | 1.03 | 0.0 |
| riptide-into-glide | 84 | 36.46 | 57.96 |  |  |  | 2.53 | 0.35 | 0.0 |

## Wind charges, pearls, TNT and hits

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| hit-knockback | 51 | 1.99 | 8.0 |  |  |  | 0.96 | 0.0 | 0.0 |
| hit-knockback-ice | 81 | 4.05 | 8.0 |  |  |  | 0.96 | 0.0 | 0.0 |
| hit-knockback-ice-water | 101 | 3.0 | 8.0 |  |  |  | 0.96 | 0.0 | 0.0 |
| hit-knockback-resisted | 51 | 0.0 | 0.0 |  |  |  | 0.0 | 0.0 | 0.0 |
| pearl-floor | 81 | 1.29 | 25.72 |  |  |  | 0.75 | 0.0 | 5.0 |
| pearl-ledge | 81 | 4.39 | 87.88 |  |  |  | 0.96 | 0.0 | 5.0 |
| pearl-long-arc | 121 | 50.88 | 1017.7 |  |  |  | 0.51 | 0.0 | 5.0 |
| pearl-wall | 81 | 2.94 | 58.88 |  |  |  | 1.69 | 0.0 | 5.0 |
| pearl-water | 101 | 8.82 | 176.41 |  |  |  | 0.0 | 4.0 | 5.0 |
| tnt-air | 77 | 5.25 | 10.24 |  |  |  | 5.94 | 0.0 | 2.0 |
| tnt-ground | 61 | 3.05 | 11.83 |  |  |  | 1.07 | 0.0 | 0.0 |
| windcharge-down-jump | 81 | 0.0 | 0.0 |  |  |  | 9.09 | 0.0 | 0.0 |
| windcharge-down-sprint-jump | 89 | 21.86 | 9.59 | 8 | 7 | 0.33 | 7.76 | 0.0 | 0.0 |
| windcharge-down-stand | 81 | 0.0 | 0.0 |  |  |  | 6.08 | 0.0 | 0.0 |
| windcharge-elytra-rocket | 92 | 104.37 | 33.45 | 4 |  |  | 9.07 | 0.0 | 0.0 |
| windcharge-fall-forgiveness | 141 | 0.0 | 0.0 |  |  |  | 9.09 | 0.0 | 0.0 |
| windcharge-side | 61 | 1.58 | 7.86 |  |  |  | 0.34 | 0.0 | 0.0 |

## Spear lunge and mace smash

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| lunge-1 | 51 | 1.0 | 9.16 |  |  |  | 0.0 | 0.0 | 0.0 |
| lunge-2 | 51 | 2.01 | 18.32 |  |  |  | 0.0 | 0.0 | 0.0 |
| lunge-3 | 51 | 3.02 | 27.48 |  |  |  | 0.0 | 0.0 | 0.0 |
| lunge-3-glide | 62 | 29.36 | 19.95 | 40 |  |  | 0.0 | 16.02 | 0.0 |
| lunge-3-hungry | 51 | 0.0 | 0.0 |  |  |  | 0.0 | 0.0 | 0.0 |
| lunge-3-look-down | 51 | 1.51 | 13.74 |  |  |  | 0.0 | 0.0 | 0.0 |
| lunge-3-sprint-jump | 59 | 17.83 | 32.33 | 8 | 7 | 0.33 | 1.25 | 0.0 | 0.0 |
| lunge-3-water | 51 | 0.0 | 0.0 |  |  |  | 0.0 | 1.03 | 0.0 |
| mace-smash-fall | 66 | 2.16 | 4.2 | 3 | 23 | 1.11 | 0.0 | 8.0 | 0.0 |
| mace-smash-low | 50 | 0.0 | 0.0 |  |  |  | 1.25 | 0.0 | 0.0 |
| mace-smash-windcharge | 75 | 0.0 | 0.0 |  |  |  | 9.09 | 0.0 | 0.0 |

## Water and lava

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| bubble-down | 110 | 4.24 | 4.32 | 3 | 16 | 0.5 | 0.0 | 6.0 | 0.0 |
| bubble-up | 110 | 5.02 | 4.32 | 3 | 32 | 1.26 | 0.62 | 0.56 | 0.0 |
| depth-strider-1 | 90 | 9.59 | 4.9 | 12 | 16 | 0.65 | 1.25 | 1.67 | 0.0 |
| depth-strider-2 | 90 | 10.35 | 4.9 | 12 | 14 | 0.67 | 1.25 | 1.67 | 0.0 |
| depth-strider-3 | 90 | 10.9 | 4.9 | 12 | 13 | 0.67 | 1.25 | 1.67 | 0.0 |
| dolphins-grace | 100 | 14.35 | 7.19 | 39 | 11 | 0.13 | 1.25 | 1.67 | 0.0 |
| flowing-water-against | 120 | 3.97 | 1.69 | 8 |  |  | 0.0 | 0.0 | 0.0 |
| flowing-water-with | 120 | 0.0 | 0.0 |  |  |  | 0.0 | 0.0 | 0.0 |
| lava-sink | 140 | 4.09 | 4.32 | 3 | 3 | 0.03 | 0.0 | 3.82 | 0.0 |
| lava-swim | 110 | 6.33 | 4.9 | 12 | 3 | 0.04 | 1.25 | 1.4 | 0.0 |
| lava-walk | 100 | 6.05 | 4.32 | 3 | 3 | 0.03 | 0.0 | 1.0 | 0.0 |
| water-bank-jump | 80 | 7.2 | 4.9 | 12 | 0 | 0 | 1.25 | 1.67 | 0.0 |
| water-exit-jump | 100 | 11.33 | 5.36 | 12 |  |  | 1.25 | 1.67 | 0.0 |
| water-eyes-under | 90 | 3.91 | 1.96 | 10 | 15 | 0.38 | 0.0 | 1.15 | 0.0 |
| water-shallow | 80 | 8.86 | 5.61 | 3 |  |  | 0.0 | 1.0 | 0.0 |
| water-sink | 80 | 4.63 | 4.31 | 3 | 15 | 0.38 | 0.0 | 2.71 | 0.0 |
| water-sneak | 70 | 4.63 | 4.31 | 3 | 15 | 0.38 | 0.0 | 5.0 | 0.0 |
| water-sprint-in | 80 | 9.2 | 5.61 | 3 | 0 | 0 | 0.0 | 2.01 | 0.0 |
| water-surface | 110 | 4.63 | 4.31 | 3 | 15 | 0.38 | 0.09 | 2.46 | 0.0 |
| water-swim-sprint | 110 | 16.2 | 5.61 | 3 | 4 | 0.43 | 0.0 | 2.01 | 0.0 |
| water-swim-walk | 110 | 11.07 | 4.32 | 3 |  |  | 0.0 | 3.34 | 0.0 |
| water-walk-in | 80 | 8.13 | 4.32 | 3 |  |  | 0.0 | 2.59 | 0.0 |
| water-wall-too-high | 100 | 7.2 | 4.9 | 12 | 0 | 0 | 1.25 | 1.67 | 0.0 |

## Falls

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| cliff-walk-off | 42 | 7.72 | 7.03 | 25 |  |  | 0.0 | 6.0 | 3.0 |
| fall-10 | 80 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 10.0 | 7.0 |
| fall-3 | 80 | 5.2 | 5.17 | 24 | 0 | 0 | 0.0 | 3.0 | 0.0 |
| fall-4 | 80 | 5.2 | 5.24 | 25 | 0 | 0 | 0.0 | 4.0 | 1.0 |
| fall-5 | 80 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 5.0 | 2.0 |
| fall-armor | 100 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 10.0 | 3.64 |
| fall-bed | 140 | 6.2 | 5.45 | 29 | 5 | 0.53 | 0.0 | 7.44 | 0.0 |
| fall-berries | 100 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 8.0 | 0.0 |
| fall-cobweb | 100 | 5.07 | 4.32 | 3 | 0 | 0 | 0.0 | 5.98 | 0.0 |
| fall-hay | 100 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 8.0 | 1.0 |
| fall-honey | 100 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 10.06 | 1.0 |
| fall-jump-boost | 100 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 7.0 | 2.0 |
| fall-ladder | 90 | 4.2 | 4.32 | 3 | 0 | 0 | 0.11 | 1.22 | 0.0 |
| fall-powder-snow | 100 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 8.0 | 0.0 |
| fall-resistance | 100 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 10.0 | 4.2 |
| fall-scaffolding | 100 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 5.0 | 2.0 |
| fall-slime | 160 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 10.0 | 0.0 |
| fall-slime-sneak | 100 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 10.0 | 0.0 |
| fall-vine | 110 | 3.2 | 4.32 | 3 | 0 | 0 | 0.0 | 8.0 | 0.0 |
| fall-water-1 | 60 | 6.67 | 4.32 | 3 |  |  | 0.0 | 20.17 | 0.0 |
| fall-water-20 | 100 | 5.2 | 4.32 | 3 | 12 | 0.37 | 0.0 | 3.09 | 0.0 |
| fall-water-3 | 100 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 8.0 | 0.0 |
| walk-off-edge | 70 | 6.25 | 4.82 | 20 | 7 | 0.26 | 0.0 | 1.0 | 0.0 |

## Ladders, vines and scaffolding

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| ladder-down | 125 | 3.01 | 4.32 | 3 | 0 | 0 | 4.62 | 0.0 | 0.0 |
| ladder-sneak | 125 | 3.01 | 4.32 | 3 | 0 | 0 | 4.62 | 0.0 | 0.0 |
| ladder-up | 95 | 3.01 | 4.32 | 3 |  |  | 3.41 | 0.0 | 0.0 |
| scaffolding-down | 127 | 3.65 | 4.32 | 3 | 25 | 0.5 | 4.25 | 0.0 | 1.0 |
| scaffolding-up | 97 | 3.65 | 4.32 | 3 | 25 | 0.5 | 4.25 | 0.0 | 0.0 |
| trapdoor-ladder | 125 | 6.66 | 4.32 | 3 | 14 | 1.0 | 6.15 | 0.0 | 3.0 |
| vine-up | 105 | 3.2 | 4.32 | 3 | 0 | 0 | 4.51 | 0.0 | 0.0 |

## Slowing and special blocks

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| berry-bush-walk | 60 | 4.62 | 4.31 | 3 | 0 | 0 | 0.0 | 0.0 | 0.0 |
| blue-ice-jump | 80 | 14.6 | 10.88 | 24 | 29 | 3.95 | 1.25 | 0.0 | 0.0 |
| blue-ice-sprint | 80 | 8.5 | 5.45 | 18 |  |  | 0.0 | 0.0 | 0.0 |
| blue-ice-walk | 80 | 6.54 | 4.19 | 18 |  |  | 0.0 | 0.0 | 0.0 |
| carpet-sprint | 80 | 8.41 | 5.61 | 3 | 7 | 0.33 | 0.06 | 0.0 | 0.0 |
| cobweb-walk | 60 | 3.05 | 4.31 | 3 | 0 | 0 | 0.0 | 0.0 | 0.0 |
| honey-jump | 80 | 3.18 | 6.84 | 0 | 3 | 0.05 | 0.38 | 0.0 | 0.0 |
| honey-sprint | 80 | 4.89 | 3.26 | 1 | 2 | 0.04 | 0.0 | 0.0 | 0.0 |
| honey-walk | 80 | 3.76 | 2.51 | 1 | 2 | 0.03 | 0.0 | 0.0 | 0.0 |
| honey-wall-slide | 70 | 4.26 | 5.61 | 3 | 0 | 0 | 0.0 | 6.94 | 0.0 |
| ice-jump | 80 | 14.53 | 10.87 | 24 | 35 | 3.93 | 1.25 | 0.0 | 0.0 |
| ice-sprint | 80 | 8.08 | 5.23 | 17 | 39 | 2.13 | 0.0 | 0.0 | 0.0 |
| ice-walk | 80 | 6.21 | 4.02 | 17 | 36 | 1.63 | 0.0 | 0.0 | 0.0 |
| mud-sprint | 80 | 8.41 | 5.61 | 3 | 7 | 0.33 | 0.0 | 1.25 | 0.0 |
| mud-walk | 80 | 6.47 | 4.32 | 3 | 7 | 0.26 | 0.0 | 1.25 | 0.0 |
| packed-ice-jump | 80 | 14.53 | 10.87 | 24 | 35 | 3.93 | 1.25 | 0.0 | 0.0 |
| packed-ice-sprint | 80 | 8.08 | 5.23 | 17 | 39 | 2.13 | 0.0 | 0.0 | 0.0 |
| packed-ice-walk | 80 | 6.21 | 4.02 | 17 | 36 | 1.63 | 0.0 | 0.0 | 0.0 |
| powder-snow-bare | 80 | 5.04 | 4.31 | 3 | 0 | 0 | 0.0 | 2.0 | 0.0 |
| powder-snow-boots | 80 | 12.95 | 4.32 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| powder-snow-out | 60 | 1.01 | 1.5 | 0 | 0 | 0 | 0.63 | 0.0 | 0.0 |
| sand-sprint | 80 | 8.41 | 5.61 | 3 | 7 | 0.33 | 0.0 | 0.0 | 0.0 |
| sand-walk | 80 | 6.47 | 4.32 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| slab-walk | 60 | 8.46 | 4.71 | 6 | 7 | 0.26 | 0.5 | 0.0 | 0.0 |
| slime-jump | 80 | 12.91 | 10.91 | 24 |  |  | 1.25 | 0.0 | 0.0 |
| slime-sprint | 80 | 2.31 | 1.54 | 1 | 2 | 0.03 | 0.0 | 0.0 | 0.0 |
| slime-walk | 80 | 1.78 | 1.19 | 1 | 2 | 0.02 | 0.0 | 0.0 | 0.0 |
| snow-layers-sprint | 80 | 8.41 | 5.61 | 3 | 7 | 0.33 | 0.25 | 0.0 | 0.0 |
| snow-layers-walk | 80 | 2.2 | 4.31 | 3 | 0 | 0 | 0.0 | 0.0 | 0.0 |
| soul-sand-jump | 80 | 5.32 | 6.99 | 0 | 7 | 0.56 | 0.0 | 1.25 | 0.0 |
| soul-sand-sprint | 80 | 4.89 | 3.26 | 1 | 2 | 0.04 | 0.0 | 1.25 | 0.0 |
| soul-sand-walk | 80 | 3.76 | 2.51 | 1 | 2 | 0.03 | 0.0 | 1.25 | 0.0 |
| soul-soil-sprint | 80 | 8.41 | 5.61 | 3 | 7 | 0.33 | 0.0 | 0.0 | 0.0 |
| soul-soil-walk | 80 | 6.47 | 4.32 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| soul-speed-1 | 80 | 9.09 | 6.07 | 3 | 7 | 0.36 | 0.0 | 1.25 | 0.0 |
| soul-speed-2 | 80 | 9.77 | 6.52 | 3 | 7 | 0.39 | 0.0 | 1.25 | 0.0 |
| soul-speed-3 | 80 | 10.45 | 6.97 | 3 | 7 | 0.41 | 0.0 | 1.25 | 0.0 |
| soul-speed-jump-to-ice | 90 | 18.78 | 13.01 | 12 | 21 | 3.68 | 0.12 | 1.25 | 0.0 |
| stair-walk | 60 | 2.2 | 4.31 | 3 | 0 | 0 | 0.0 | 0.0 | 0.0 |

## Effects and enchantments

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| blindness-sprint | 80 | 6.47 | 4.32 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| haste-sprint-jump | 80 | 11.01 | 12.03 | 12 | 13 | 1.82 | 1.25 | 0.0 | 0.0 |
| jump-boost-1 | 90 | 0.0 | 0.0 |  |  |  | 1.84 | 0.0 | 0.0 |
| jump-boost-2 | 90 | 0.0 | 0.0 |  |  |  | 2.52 | 0.0 | 0.0 |
| jump-boost-5 | 90 | 0.0 | 0.0 |  |  |  | 5.1 | 0.0 | 0.0 |
| jump-boost-slime | 90 | 0.0 | 0.0 |  |  |  | 2.52 | 0.0 | 0.0 |
| jump-boost-sprint-jump | 80 | 9.57 | 11.32 | 16 | 10 | 1.01 | 2.52 | 0.0 | 0.0 |
| levitation-1 | 70 | 2.49 | 3.7 | 15 |  |  | 3.01 | 0.0 | 0.0 |
| levitation-2 | 70 | 2.49 | 3.7 | 15 |  |  | 6.02 | 0.0 | 0.0 |
| levitation-then-slow-falling | 200 | 0.0 | 0.0 |  |  |  | 5.03 | 0.0 | 0.0 |
| mining-fatigue-sprint-jump | 80 | 11.01 | 12.03 | 12 | 13 | 1.82 | 1.25 | 0.0 | 0.0 |
| nausea-sprint-jump | 80 | 11.01 | 12.03 | 12 | 13 | 1.82 | 1.25 | 0.0 | 0.0 |
| slow-falling | 160 | 5.2 | 4.32 | 3 | 0 | 0 | 0.0 | 12.0 | 0.0 |
| slowness-1 | 60 | 7.33 | 3.67 | 3 | 6 | 0.21 | 0.0 | 0.0 | 0.0 |
| slowness-2 | 60 | 6.04 | 3.02 | 3 | 6 | 0.18 | 0.0 | 0.0 | 0.0 |
| slowness-4 | 60 | 3.45 | 1.73 | 3 | 5 | 0.1 | 0.0 | 0.0 | 0.0 |
| slowness-7 | 60 | 0.0 | 0.0 |  |  |  | 0.0 | 0.0 | 0.0 |
| speed-1 | 80 | 10.1 | 6.73 | 3 | 7 | 0.4 | 0.0 | 0.0 | 0.0 |
| speed-2 | 80 | 11.78 | 7.86 | 3 | 8 | 0.47 | 0.0 | 0.0 | 0.0 |
| speed-sprint-jump | 80 | 11.9 | 13.28 | 12 | 13 | 1.95 | 1.25 | 0.0 | 0.0 |
| swift-sneak-1 | 60 | 3.88 | 1.94 | 3 | 5 | 0.11 | 0.0 | 0.0 | 0.0 |
| swift-sneak-2 | 60 | 5.18 | 2.59 | 3 | 6 | 0.15 | 0.0 | 0.0 | 0.0 |
| swift-sneak-3 | 60 | 6.47 | 3.24 | 3 | 6 | 0.19 | 0.0 | 0.0 | 0.0 |

## On foot

| Recording | Ticks | Distance | Top speed | Ticks to 90% | Ticks to stop | Coast | Rise | Drop | Damage |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| back | 40 | 4.31 | 4.32 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| crawl | 60 | 2.2 | 4.31 | 3 | 0 | 0 | 0.0 | 0.0 | 0.0 |
| crawl-tunnel | 90 | 0.2 | 2.04 | 0 | 0 | 0 | 0.0 | 0.0 | 0.0 |
| crawl-tunnel-sprint-jump | 90 | 0.2 | 4.0 | 0 | 0 | 0 | 1.25 | 0.0 | 0.0 |
| head-bump | 50 | 0.0 | 0.0 |  |  |  | 0.2 | 0.0 | 0.0 |
| jump | 60 | 7.84 | 5.58 | 24 |  |  | 1.25 | 0.0 | 0.0 |
| sneak | 50 | 1.94 | 1.3 | 3 | 5 | 0.07 | 0.0 | 0.0 | 0.0 |
| sneak-edge | 80 | 2.89 | 1.3 | 3 | 8 | 0.1 | 0.0 | 1.0 | 0.0 |
| sneak-stop | 80 | 1.94 | 1.3 | 3 | 5 | 0.07 | 0.0 | 0.0 | 0.0 |
| sprint | 60 | 11.22 | 5.61 | 3 | 7 | 0.33 | 0.0 | 0.0 | 0.0 |
| sprint-jump | 60 | 14.85 | 12.2 | 12 |  |  | 1.25 | 0.0 | 0.0 |
| sprint-jump-stop | 61 | 5.03 | 9.61 | 10 | 17 | 2.08 | 1.25 | 0.0 | 0.0 |
| sprint-stop | 80 | 8.41 | 5.61 | 3 | 7 | 0.33 | 0.0 | 0.0 | 0.0 |
| stand-jump | 41 | 0.0 | 0.0 |  |  |  | 1.25 | 0.0 | 0.0 |
| step-up-jump | 60 | 7.8 | 5.61 | 21 |  |  | 2.25 | 0.0 | 0.0 |
| step-up-walk | 60 | 2.2 | 4.31 | 3 | 0 | 0 | 0.0 | 0.0 | 0.0 |
| strafe-45-air-sprint-jump | 61 | 15.0 | 12.29 | 12 |  |  | 1.25 | 0.0 | 0.0 |
| strafe-45-sprint | 61 | 11.45 | 5.73 | 3 | 7 | 0.34 | 0.0 | 0.0 | 0.0 |
| strafe-45-sprint-jump | 61 | 14.12 | 11.45 | 12 |  |  | 1.25 | 0.0 | 0.0 |
| strafe-45-walk | 61 | 8.81 | 4.41 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| strafe-left | 60 | 8.63 | 4.32 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| strafe-right | 60 | 8.63 | 4.32 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| strafe-straight-sprint | 61 | 11.22 | 5.61 | 3 | 7 | 0.33 | 0.0 | 0.0 | 0.0 |
| strafe-straight-sprint-jump | 61 | 14.85 | 12.2 | 12 |  |  | 1.25 | 0.0 | 0.0 |
| strafe-straight-walk | 61 | 8.63 | 4.32 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| turn | 60 | 8.58 | 4.29 | 3 | 7 | 0.25 | 0.0 | 0.0 | 0.0 |
| use-bow-walk | 80 | 6.04 | 4.32 | 44 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| use-eat-jump | 80 | 6.34 | 5.23 | 48 | 7 | 0.39 | 1.25 | 0.0 | 0.0 |
| use-eat-sprint | 80 | 9.47 | 5.61 | 35 | 7 | 0.33 | 0.0 | 0.0 | 0.0 |
| use-eat-walk | 80 | 7.59 | 4.32 | 35 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| use-shield-walk | 80 | 6.04 | 4.32 | 44 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| walk | 60 | 8.63 | 4.32 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
| walk-stop | 80 | 6.47 | 4.32 | 3 | 7 | 0.26 | 0.0 | 0.0 | 0.0 |
