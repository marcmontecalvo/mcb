# Handover: the tower and the base dome in survival (December 30, #105)

The work moved off the MacBook to Caine while the tower was in the simulator.

**Read the first section.** The others were written earlier that day; where they differ, the first holds.

## State on the MacBook (December 30, 8:10 PM EST)

- **The tower is being built live on the MacBook**: instance `tower` (game port 25596), job `live-3f7a64`, ten survival bots, 241,600 of 337,464
  blocks, the front between y 120 and 137. The `--go-on` line below still holds. The world as it came from Caine is kept in
  `runtime/backups/tower-live-3f7a64-world.zip`, the one from before the last restart in `tower-live-latest.tgz`.
- **On main:** PR 220, 228, 233 and 234. On the branch after that: parity rows 341 to 346 (way over the stairs, whole stacks from far down,
  the step out over the edge of a floor, two rules for wide sites kept off small ones).
- **Pace.** 1,400 blocks a minute on lower floors, 300 to 600 now. It fell to 80 in the open halls from y 107 on until `Ledges`.
- **A restart costs some minutes of walking**, since every bot chooses its work and its trips anew: collect changes before one.
- **What the operator replaced:** 16 deaths took some 11,000 blocks and 700 scaffolds. Full shulker boxes and scaffolding were given for them.
- **The MacBook has to stay on power.** Its battery ran out at 7:20 PM and everything stood still for 20 minutes. `caffeinate -i -s -t 43200`
  keeps it awake with the lid shut. Not tied to the driver (`-w`): it slept again at 9:54 PM in the minute of a restart.
- **The dome in the simulator:** the hole takes 61,000 blocks of digging, so four diamond shovels a bot (an iron one is worn out after 250 blocks).
  A live world for it needs ground at least 15 deep; the flat worlds here have 4.
- **Next:** the rest of the tower and its `--check`; the dome in the simulator, then live on an instance of its own; one live check of issue 58's
  large house, whose numbers are in [DECISIONS.md](DECISIONS.md).

## State when it left Caine again (December 30, 10:38 EST)

Branch `claude/project-thread-6auyxb`. No pull request is open for what is on it.

### On main

PR 213 and 216 (site digging, `Trips`, the tower's higher floors, boxes with books, potions and trimmed armor). The corrected
dome drawing (PR 214) and Nether portal travel (PR 217) are on main too, from other threads.

### On the branch, not merged

| What | State |
|---|---|
| Stepping over a garden wall, thin tops and lightning rods, `WayWatch` (a way is searched again only when a block along it changed) | the full core `check` passed |
| A thin pane under the middle of a body holds it (`RouteGeometry.sweep`) | the route tests pass |
| `CarpetBodyAdapter.clear`: a bot kept on a wall comes back on top of it | compiles. The first try did not work live (the chunk was not loaded yet); the correction has never run on a server |
| A plain walk is looked for first (`PlanRequests.search`, `WalkRules.onFootFirst`), on wide sites only | `PlanRequestsTest` passes |
| `WayLegs` and `SiteWalks.way`: a bot whose search gives up is led along the way the crew's map knows | `WayLegsTest` and `WideSiteTest` pass, never run live |

The full `check` with the plain walk on for every job failed four tests: `BigDoorSimTest` (5x5 door, 32 scaffolding),
`GatherScenariosTest.g3ThreeBodiesMineOreApart`, `NavigatorSimulationTest.aWalkToAStandEndsWithTheBodyAtRestOnItsCentre` and
`SiteWalkChurnTest`. It changes the order of work, so it is now for wide sites only. **They have not been run since.** Not run on this
branch at all: the `mcb-body` and `mcb-lab` tests and game tests, the Python tests, ruff.

Seen on the way: the 5x5 door is fragile whatever the search. Of eight amounts of scaffolding from 28 to 40, two fail without the
plain walk (28, 30) and three with it (31, 32, 33). It ends `blocked` with scaffolding left and no tower planned for the last cells.

`scripts/bigbuild-caine/` holds the small helper scripts used here. Their paths are Caine's, and ruff has not seen them: fix or
drop them before a merge.

### The live tower

- Job `live-3f7a64`, instance `tower`, ten survival bots, stopped at 78,479 of 337,464 blocks after 93,197 ticks. The saved world was
  compared with the drawing: 78,704 blocks stand right, the highest about 33 above the ground.
- The log has no "Saving chunks" line for the last stop, so it was probably not a clean one. The last full save is of 10:35:33, with
  some chunks up to 10:37:56. The save can be read, and a build that goes on compares every block with the world.
- 550 to 850 blocks a minute, 12 to 17 ticks a second. Two bots stood still at the end: `141b` (inside a wall after a restart) and
  `0f25` (no way found to the next floor). The branch has a fix for each, see above. `4f09` counted 80 `busy`; not looked into.
- The mod on the server is commit `a4d0ca99d`, older than the branch tip: build and install the mods first.

To go on, on a server instance `tower` with that world in it (in the folder of the checkout):

```
uv run --locked python scripts/live-build.py --survival --build tests/fixtures/schematics/tower-large.build.json --origin 100 -60 100 --feet 145 -60 92 --along x --bots 10 --check --go-on live-3f7a64
```

with `MCLAB_INSTANCE=tower` and `MCLAB_SHARED_RUNTIME` set to the main checkout's `runtime`. `scripts/bigbuild-caine/again.sh` does
all of it on Caine: stop, install the mods, go on.

### The world is not in git

It is on Caine: `D:\mcb\runtime\instances\tower\server\world`, 13 MB, and packed with its settings in
`D:\mcb\runtime\backups\tower-live-3f7a64-20261230.zip`, 1.6 MB. Nothing was sent anywhere. Ways to the MacBook: a shared folder,
a USB stick, or `scp` between the two. Unpack `world` into `runtime/instances/tower/server/` there. Without it the tower starts again from nothing.
The simulator's saves (`D:\mcb-wt\bb-scratch\sv2`, about 161 MB) are not needed: a run gets there by itself. The one furthest on is `high-40000`.

### What Marc wants

- Boxes and portals, in Marc's words: "They will obviously need to improve the travel and carry shulker boxes. Maybe build nether portals to teleport from the
  bottom to the top". Agreed order: the boxes first, then measure the climbing and compare a portal with a bubble column.
- Large house (issue 58): "if 55% is as good as we can reasonably get then its fine. If there are big gaps or waiting or whatever then fix it".
- No time on the plain hill round the dome; terrain only where it is part of the design.

### Next

1. Run every test on the branch, merge main in, pull request, merge.
2. Go on with the live tower with the new mods; check that all ten bots work.
3. **Boxes** (nothing written yet). The plan: a bot about to fetch from boxes far below its work breaks the box itself, takes it up
   (as many as it has slots for) and sets it down by the work with `Unpack`, which today only knows the ground beside the site.
   - The box in the site is marked with `BuildBoard.expectScaffold`, so the clean-up takes it out at the end; `Crew.guarded` keeps it until then.
   - The ledger's scope (`BuildJob`, `ctx.ledger().scope`) leaves out all in the site: such a box has to be let in.
   - While it is fetched, its contents are reserved for the bot (`ledger.reserve`), so nobody else sets out for it.
   - The spot is free floor that no block of the drawing goes into, with most cells round it free, so that no corridor is shut.
4. **Climbing.** First look, 25 to 30 blocks up: about 45% of the walking ticks go into walks that change floors (`wk.py`).
   Portals: travel is on main (PR 217). Building one belongs to the thread "Teach bots Nether travel and combat". Its calculation, not tried live: the two overworld portals at
   least 20 blocks apart sideways, two portals about 17 apart in the Nether, some 20 seconds a trip at any height, up to four portals and 40 obsidian.
5. Finish the tower in the simulator, then the dome: simulator first, with the corrected drawing (206,312 blocks, 415 boxes, more
   shovels than three a bot, ground at least 15 deep), then live.
6. Large house: time one and three bots again, fix what is worth it, check once live, close issue 58 with the numbers. Known in the
   simulator: three bots take 54% of the time of one; 95% of the waiting is for a teammate with the last blocks of a small layer.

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
