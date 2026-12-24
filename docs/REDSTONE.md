# Redstone devices

Bots build redstone devices from drawings known to work, then try them: they throw the switch and look whether the device does what
it should. They do not invent circuits (DECISIONS "Redstone is tested in the real game"). Unit `mcb-core/redstone` ([API](../mcb-core/redstone/API.md)).

## The devices

| Device | What it does | GameTest | Built and tried live |
|---|---|---|---|
| `repeater_clock` | A lamp blinks while the lever is on | yes | creative, December 24 |
| `button_dispenser` | One press of the button, one loaf of bread | yes | creative, December 24 |
| `iron_door` | An iron door with a button on each side, which shuts itself | yes | creative, December 24 |
| `piston_door` | A lever shuts and opens a doorway two by two | yes | creative, December 24 |

## A drawing

One file per device, `mcb-core/redstone/src/main/resources/mcb/devices/<id>.json`:

- `key` and `layers`: the blocks, from the bottom layer up, each row from west to east and the rows from north to south. `.` is air, a space
  leaves what is there. **It is drawn switched off**, so that nothing runs while it is built.
- `parts`: the cells that have a name.
- `holds`: what is in a part's slots.
- `trial`: the steps that show it works. A step uses a switch (`use`) or only watches, for so many `ticks`, and says what it expects of
  the parts: that a value `stays` (after `settle` ticks), `ends` as something, `turns` so many times and at what beat (`every`), or
  that an item `drops` near a part. `shows` names the block's property; without it the block itself counts.

To add one: write the drawing, name it in `Devices`, and give it a test in `DeviceTests`. A device with no test fails the build.

## The same trial three times

| Where | What runs it | What it proves |
|---|---|---|
| Unit tests | `TrialTest`, `TryDeviceJobTest` | that a device that does not work is found out |
| GameTest | `DeviceTests` in `mcb-lab`, turned all four ways | that the drawing works in the real game |
| Live | job `try_device`, by the bot that built it | that what the bot built works |

`RedstoneBasics` tests the rules of the game that the devices count on. When a device fails after a game update, these tell whether the game changed.

    mcb-lab/gradlew -p mcb-lab runGametest [-Ptests=<name>]                      # seconds; part of the mcb-lab build
    MCLAB_INSTANCE=<name> uv run --locked python scripts/check-redstone.py --origin 0 -60 0 [--only iron_door] [--rotation 90]

The live check leaves what it built standing.

## Asking for one

- `job_start` with kind `creative_build` or `build` takes `device: <id>` in place of `template`.
- `job_start` with kind `try_device`: `{device, origin, rotation?, mirror?}`, the same as it was built with. It ends DONE, or FAILED
  `does_not_work` with what was seen instead.

## Next

The order is Marc's (December 23): simple devices first, then doors, then sorting systems. Sorters need a trial that puts items in and
looks into chests. The issues are in the [ROADMAP](ROADMAP.md#redstone).
