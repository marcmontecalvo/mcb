# Handover: the tower and the base dome in survival (December 30, #105)

The work moved off the MacBook while the tower was in the simulator. Branch `claude/project-thread-z27j0g`.

## Done

- The mansion in survival, live: 81,770 of 81,785 blocks (PRs 208, 210, 211, all on main). Its world is on the MacBook, instance `mansion`.

## On this branch, not on main

- `perf(building)`: a plan of a large build looks 20,000 blocks of structure ahead and only counts the rest (`LiveRows.limit`,
  `PlaceRules.AHEAD`, `PlaceList.far`, `Crew.lookFurther`). A tick of the tower's first storeys took up to 137 ms in the simulator and
  takes 15 to 35 ms with it.
- Tests: the full building run had one failure, `PlanTimingTest.reportsTheUpdateTimeOnTheMansion`, which counted only the cells in the
  plan. The test now adds `far()` and passes, with `PlaceRulesTest`. **The full building and creative tests have not been run again
  since**, nor the mods, the Python tests or ruff.
- `scripts/bigbuild/`: the scripts used on the Mac, see its README.

## The tower in the simulator

`tower-large.build.json`, 337,464 cells, 157 x 273 x 87, 206 boxes, ten bots. Stopped at 60,070 blocks after some 57,000 ticks; no fault stopped it.

- The pace fell from about 1,100 blocks per 1,000 ticks to 300 to 500 from 55,000 blocks on. **The cause is not found.** What was seen then:
  1,220 scaffolds stood and the crew had 1,280 to begin with; the bots mostly walked for three cells or more, or fetched; 3,012 tasks were
  open over some twenty layers, single cells left at y 66 to 72 while others worked at 87.
- Nothing above that height has been tried.
- The tower's origin has to be at y 47 or lower (it is 273 tall). A flat world with ground at -60 is fine.

## Next

1. Find why the pace falls, from a run of its own (the first 55,000 blocks take about 25 minutes in the simulator).
2. Run the tower to its top in the simulator, fix what breaks, all tests, merge.
3. Live on a new server of its own: `scripts/live-build.py --survival`, `--go-on` after a restart, `--again` for a build that ended.
4. The same for the base dome without its hill (`dome-base-only.build.json`).

What else is open for wide sites is in [ROADMAP.md](ROADMAP.md), the rules in [BUILDING.md](BUILDING.md#large-sites).

## Only on the MacBook

- The worlds of all servers, under `runtime/instances/<name>/` of the main checkout.
- `runtime/bigbuild-sim/tower-55000`: a save of the simulator at 59,071 blocks. It is not needed: a new run gets there by itself.
