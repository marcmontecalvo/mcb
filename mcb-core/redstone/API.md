# redstone API (`com.vulpine.mcb.core.redstone`, project `:redstone`)

Redstone devices known to work, and trying one out in the world. No Minecraft types. What they are and how to add one:
[docs/REDSTONE.md](../../docs/REDSTONE.md).

| Type | Use |
|---|---|
| `Devices` | `ids()`, `get(id)`, `get(id, with)` for other items than the drawing's, `asked(payload)` for a job's request: the library, one drawing each in `mcb/devices/<id>.json` |
| `Device` | `build()` is its build file as plain Java; `at(origin, rotation, mirror)` tells where a named part is; `trial()` the steps that show it works |
| `Trial` | Watches a device through a `WorldView` and a `DropView`. Call `tick()` once a game tick; when `turn()` asks for something (use a switch, fill a chest, look into one), do it and say `done(what was inside)`. Then `over()`, `works()`, `why()`, `report()` |
| `BuildAndTryJob` | A build of a device whose bodies then try it (`try: true`); of the build's own kind. `of(..)` also writes a finished device into the book |
| `Standing` | A device where it stands: `at(part)`, `box()`, `read(payload)`, `save()` |
| `DeviceBook` | The devices that were built, by dimension: `add`, `remove`, `nearest(dimension, id, from)`, `save`/`load` as plain data |
| `RunDeviceJob` | Kind `run_device`: a body switches, loads or empties a device it finds in the book |
| `TryDeviceJob` | Kind `try_device`: a body goes to each switch or chest and does what the trial asks |
| `Circuits` | Watches the redstone of any build beside its drawing: `tick()` until `over()`, then `machines()`, `asDrawn()`, `report()` |
| `CheckCircuitsJob` | Kind `check_circuits`: does that for a template while its bodies wait; with `use` they try its switches, and `for_looks` counts those wired to nothing; `purposes` tells what each machine is for, and with `prove` whether it does that |
| `purpose.Purposes` | `of(plan, data)`: a `Purpose` for each thing a machine of any drawing does: `kind`, `what`, `because`, and `trial`, which begins a `Proof` in the world |
| `purpose.Scene` | What a trial sees: the blocks, what lies about, and who walks or rides there |
| `purpose.Proof` | Finds out whether it does that. Like `Trial`: do what `turn()` asks (use, look, put, take, throw, hatch, stand near; a rail stands for the cart on it), then `done(inside)` or `failed(why)`, and `tick()` until `over()`; then `verdict()` and `saw()` |

`Trial` keeps the values of every tick of the running step, from before the switch is used, so a change in the very tick of the click counts.
