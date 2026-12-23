# Creative builder: handover note

Updated at each step. Branch `creative-build`, worktree `mcb-wt/creative`.

## Goal (Marc)

A from-scratch creative-only house builder with its own flying, with nothing carried over from the
survival builder. One bot. Survival building stays as it is.

## Where it is

Package `mcb-core/creative` (`com.vulpine.mcb.core.creative`):

| File | Does |
|---|---|
| `Air`, `Flyer`, `FlyPath` | where a flying body fits, following a path, finding one |
| `BlockMatch`, `Step` | is a cell right, and the next single action to make it right |
| `Hands` | can this step be done from this spot (reach, own body) |
| `Exits` | is a spot open to the outside |
| `Detour` | temporary filler bridge, and digging through and repairing |
| `CreativeBuildJob` | the job: groups, work, shelve, unstick, refill, go home, final check |

Status: all written. `:creative:test` has 78 tests and 1 is red: `HouseTest.theLargeHouse`.

- Small house offline: DONE in 142 ticks, all 100 cells right.
- Large house offline: not finished within 2761 ticks (the old patched builder's time). 6 of 4410
  cells are still air, in two shapes. Cause not diagnosed yet:
  - two hoppers facing each other, (4,67,2) facing east and (5,67,2) facing west;
  - a double birch slab with a hanging lantern under it, twice: (20,67,1)/(20,66,1) and
    (20,67,9)/(20,66,9).
  - Snapshot at the end: placed 1218, pending 7, shelved 4, restoring 0, `failed` empty.

## Next

1. Find why those 6 cells never go in (small tests of the two shapes first), fix, large house green.
2. Compare the large house's ticks with 2761.
3. Factory in mcb-body next to `BuildJobs.java`, registered in `BodyHub`; add `creative` to
   `coreUnits` in `mcb-body/build.gradle`; wire `run-build.py --creative` to it.
4. Rebuild and install mods on the `creative` instance (`MCLAB_INSTANCE=creative`), one live large
   house with 1 bot, checked once a minute.
5. Remove the creative patches from `building` and `reach`.
6. Full tests, coverage, ruff, docs, merge to main, stop the `creative` server.

## Watch for

- Grass and dirt spreading, which would make a finished cell wrong again.
- Search time on the server's main thread.
- Hanging lanterns in houses each needing a dig.

## Moving to Caine (2026-12-23)

- The branch is on GitHub. Nothing is merged and there is no pull request.
- No code has changed since 1624184b, only this note and two helper scripts. The next step is
  still number 1 above; nothing about the 6 cells has been diagnosed.
- Ideas for them, not checked: each hopper may need the other one there to click on, so one of them
  may need temporary filler; the double slab may have no neighbour to be placed against.
- The `creative` server instance (game 25582, bridge 8802, lab 8901, supervisor 9002) is on the
  MacBook only and holds old mods from 77c2ff02. Caine needs its own: set `MCLAB_INSTANCE=creative`
  for every mclab command and script, and see "Several servers at once" in `LAB_OPERATIONS.md`.
  Never touch the default `lab` server. The instance's java command line and `supervisor.json`
  contain tokens: don't print them.
- Offline tests: in `mcb-core`, `gradlew :creative:test --continue --dependency-verification lenient`,
  then `scripts/analysis/failed_java_tests.py creative`. `HouseTest` prints a `HOUSE` line per house.
- Live run (step 4), from the repo root:
  `uv run --locked python scripts/run-build.py --start -24 64 56 --seed 31415926 --build
  tests/fixtures/schematics/house-large.build.json --dx 3 --dz 2 --rotation 0 --margin 1 --bots 1
  --creative`, watched with `scripts/analysis/watch_build.py <newest run folder> 60 3`.
- Creative patches to remove (step 5) are in `building` (`Crew`, `Smelting`, `Supplies`,
  `TracedBody`) and `reach` (`ScaffoldSpots`, `Batch`, `ReachWorld`, `ReachCheck`, `Spots`,
  `HoverPlan`, `SpotSearch`), from commits 040fed66, 77c2ff02, 8bf5a0e4, 14987a0c, 8f57279e,
  f431a48c, 0b795fc8 and probably b2ef3057, plus `CreativeLargeHouseTest` and its stage file. Check
  first which creative uses are older than this work. Keep f1b72d3a (`run-build --creative`).
- Not run on the current code: pytest, ruff on the whole repo, the full module tests, coverage.

## Working notes

- `Face` is in `core.reach`, not `core.world`.
- Context fills fast in this work: read files by line range, send command output to a file and read
  only its end, commit after each piece.
