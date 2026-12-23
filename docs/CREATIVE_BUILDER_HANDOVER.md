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

Status: all written; `:creative:test` not green yet.

## Next

1. `:creative:test` green.
2. Small and large house offline, 1 body. The old patched builder took 2761 ticks for the large one.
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

## Working notes

- `Face` is in `core.reach`, not `core.world`.
- Context fills fast in this work: read files by line range, send command output to a file and read
  only its end, commit after each piece.
