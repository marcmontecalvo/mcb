# Handover: bots use their abilities in arena fights (#82, #86, #88) - 2026-12-23

## State
- All code and docs are on `main` (last code/docs commit `384199f5`). Nothing is uncommitted.
- This branch, `claude/project-thread-gtq120`, adds only this note and `handover/`. Continue from latest `main`; do not merge this branch.
- On the MacBook: worktree `/Users/marc/repos/mcb-wt/abilities`. `runtime` there is an untracked symlink to the main checkout's runtime; never commit it.
- Test server: instance `play-abil` (game 25584, bridge 8805, supervisor 9004, control 8795; superflat, feet y=-60), MacBook only. Stopped. Its installed mod predates the hurt-dig fix: rebuild and install first. `arena-abil` and `abil` are also mine and stopped.
- Other threads' servers and hosts are not ours: shared `arena`, the play instance, `play-boss2` and the `mcb-wt-boss` hosts, `zombie3`, `creative` and its supervisor.

## Goal
Bots should use an ability when it suits the fight, not every time they hold the item (Marc said this about pearls). Find abilities never chosen in live fights and fix why.

## Tests
- Pass: mcb-core combat 487, companion 311, sim 579; whole-repo `ruff check .` and `ruff format --check .`.
- Not rerun since the last merge of main: full mcb-core, mcb-body verify tasks, pytest.

## Live results (hard difficulty; kit I = sword, axe, bow, shield, armor, food)
- evoker+vindicator: 5 of 8 killed, 1 death, 2 ended clear at low health. Older code: 3 of 10. This is BEFORE the hurt-dig fix, which has never run live.
- The death: the bot dug in with the vindicator 1.4 blocks away. The fix makes it run first (`Guard.spoilsDigging`, `Guard.digRoom`; `Defender` still digs in when cornered).
- Older code, not rerun: evoker 3/3, vindicator 3/3, zombie*3 3/3, ravager 2/3.
- Lancer lost 8 of 8 to the trident kit in an arena duel. Cause not proven.

## Findings
- Mob types in combat code are full ids (`minecraft:vindicator`). Bare names silently miss.
- Endermen are not in `HOSTILE`, so `Guard.decide` never treats them as a threat.
- Threat radius is 12 but a vindicator needs 15.8 blocks to dig safely, so one between 12 and 15.8 is not seen.
- Vexes do 9-18 damage while the bot melees the vindicator. Open.

## Next
### #82 night defence
1. Rebuild and install, start `play-abil`, then run:
   `MCLAB_INSTANCE=play-abil timeout 570 uv run --locked python scripts/combat-trial.py --weapons I --mobs evoker+vindicator --repeat 8 --stop-after-identical 9 --timeout 60 --arena 21,-60,40 --out <dir>`
2. Find the cause of the lost ravager fight: `results/companion/trials/20261222T235246Z.json` (copy: `handover/ravager-20261222T235246Z.json`).
3. Reduce vex damage during the vindicator melee.
4. Regressions: vindicator, zombie*3, evoker, ravager. Then `--ordered`, the raid ladder, a lone spear against a group, night (`--time midnight`), the `guard` job, beds.
5. Fill live results into rows 111-113 of `docs/migration/FIX_PARITY_MATRIX_2026-12-07.md` and comment on the issue.
### #88 raids
Rerun `raid-ladder` and 2v2 pairs against `--solo`; the observation gap after a bot dies; player health in `arena_status`; the parked raid work.
### #86 team PvP
Signed textures for team skins; a PvP series on ranged targeting; 2-bot PvE; 2v2 with one person and one bot per team.
### Docs
ARENAS.md (lagoon), ARENA_RUNTIME, DECISION_MATRIX, COMBAT_ABILITIES, a parity row for the water-aware dive. Check the paths still exist after #97.

## Helpers in `handover/`
Paths inside point at the old MacBook scratchpad and worktree; adjust before use.
- `gr.sh <project-dir> <tasks>`: Gradle with the repo's JDK, e.g. `gr.sh mcb-core :combat:test --tests '*GuardTest*'`.
- `cycle.sh <server pid> <host pid>`: rebuild, install and restart `play-abil`. It expects both running.
- `tsum.py`, `tr.py`, `rows.py`, `tl.py`, `win.py`: short printers for trial JSON and event databases.
