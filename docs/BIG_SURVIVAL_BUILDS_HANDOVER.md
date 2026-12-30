# Handover: the tower and the base dome in survival (December 30, #105)

The work moved off the MacBook to Caine while the tower was in the simulator.

## Done

- The mansion in survival, live: 81,770 of 81,785 blocks (PRs 208, 210, 211, all on main). Its world is on the MacBook, instance `mansion`.

## Since the mansion

- `perf(building)`: a plan of a large build looks 20,000 blocks of structure ahead and only counts the rest (`LiveRows.limit`,
  `PlaceRules.AHEAD`, `PlaceList.far`, `Crew.lookFurther`). A tick of the tower's first storeys took up to 137 ms in the simulator and
  takes 15 to 35 ms with it.
- Tests: the full building run had one failure, `PlanTimingTest.reportsTheUpdateTimeOnTheMansion`, which counted only the cells in the
  plan. The test now adds `far()` and passes, with `PlaceRulesTest`. **The full building and creative tests have not been run again
  since**, nor the mods, the Python tests or ruff.
- The scripts used on the Mac (`scripts/bigbuild/`) stay on `claude/project-thread-z27j0g` and are not on main.

## The tower in the simulator

`tower-large.build.json`, 337,464 cells, 157 x 273 x 87, 206 boxes, ten bots. Stopped at 60,070 blocks after some 57,000 ticks; no fault stopped it.

- The pace fell from about 1,100 blocks per 1,000 ticks to 300 to 500 from 55,000 blocks on. One cause: a bot took the nearest zone
  as the crow flies, whatever its floor, so the crew went up and down for one to three blocks. `Trips` weighs the walks now
  ([BUILDING.md](BUILDING.md#large-sites)): from the save at 51,241 blocks the crew places 15 to 30% more; on the lower floors it makes no difference.
- The drawing has no stairs between its floors, so every trip to the boxes goes over scaffolding.
- Nothing above that height has been tried.
- The tower's origin has to be at y 47 or lower (it is 273 tall). A flat world with ground at -60 is fine.

## Next

1. Run the tower to its top in the simulator, fix what breaks, all tests, merge.
2. Live on a new server of its own: `scripts/live-build.py --survival`, `--go-on` after a restart, `--again` for a build that ended.
3. The same for the base dome without its hill (`dome-base-only.build.json`).

What else is open for wide sites is in [ROADMAP.md](ROADMAP.md), the rules in [BUILDING.md](BUILDING.md#large-sites).

## Only on the MacBook

- The worlds of all servers, under `runtime/instances/<name>/` of the main checkout.
- `runtime/bigbuild-sim/tower-55000`: a save of the simulator at 59,071 blocks. It is not needed: a new run gets there by itself.
