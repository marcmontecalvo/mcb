# Handover: bots build their own nether portals (2026-12-30)

Branch `claude/project-thread-boyryh`, off `main` after PR 217 (travel, bridges, first fights, merged). **Not ready to merge:**
the repeated live trials failed, and the full checks have not run on it. Stopped on Caine so that the work can go on on the MacBook.

## Done
- `base/tend/PortalLinks`: which portal the game takes a body to, height included. `base/tend/PortalSpot`: where one can stand, and its
  drawing (10 obsidian, and one plain block in a top corner, as the top row has nothing else to be placed against).
- `companion/PortalJob` (kind `portal`): `at` and `to`. Without `to`, one portal beside the bot. `to` in the other dimension: both ends, and the
  end the game made on the way is broken when it is the nearer one (one that stood there before is not). `to` in the same dimension (top of a
  tower): four portals, two of them in the nether. It runs the build job on its own body (`Gates.Yard`, `Abroad`, `OwnRoute`).
- `GotoJob`: with 10 obsidian, a flint and steel and a plain block, a bot builds a portal sooner than walk over 200 blocks to a known one.
- Build payload `phase: "set_in"` (`mcb-body/BuildJobs`): no levelling of the ground, everything after it.
- Order `portal` (`intents.json`, `Arguments`, `JobPlans`), its name in the MCP text, `scripts/check-nether.py` cases `raise`, `own_way`, `both_ends`, `up_tower`.

## Checks
- Passed: the `companion` unit's tests on the last code. `base` tests passed with the corner in the drawing; `orders` tests passed when the order was added.
- Not run: the full `mcb-core` build (stopped part way, in `:building:test`), `mcb-body` and `mcb-lab` builds with the GameTests (`mcb-body` was
  only assembled), the Python tests (`tests/test_companion_intents.py` was changed), ruff on the whole repo, coverage.

## Live trials (server `nether-walk`, seed 20261123, hard)
| Case | Result |
|---|---|
| `raise`: one beside the bot, there and back | passed, 16 s |
| `own_way`: goto nether with no portal near | passed |
| `both_ends`: far end 11 blocks from where the game puts it | passed once (22 s), then **0 of 3** |
| `up_tower`: bottom to top, 140 blocks apart | passed once (131 s); each nether portal then led to its own end |

The three failures of `both_ends`, one after the other:
1. `building the portal: blocked` after 38 s; the bot was in the nether at 19680 76 -4, the wish at 19675 80 0.
2. The bot died in the nether at 20074 87 510 after 85 s. Cause not looked at.
3. `breaking the portal the game made: blocked` after 70 s; the bot was at 20453 80 999, on the wished floor. The game's portal was near 20431 116 986.

`up_tower` did not run again: the server stopped answering rcon. The full core build ran on the same machine during these three, and the
server log shows stalls of up to 32 s. That explains the timeout. It is not known to explain the three failures, so do not write them off to it.

Ideas not checked:
- 1 and 3: which cell the build could not do. The job only passes on `blocked`; have `PortalJob.said` name the cell and its refusal from the
  build's snapshot. For 3, `takeDown` starts the build from wherever the bot is, 36 blocks below the portal it has to break: it may have to walk there first.
- 2: read the server log and the defence events round the death (mob, lava or fall).

## Next
1. Find the causes above and fix them, then `both_ends` and `up_tower` several times each, with nothing else heavy running.
2. Docs still to write: NAVIGATION, COMPANION, COMPANION_ABILITIES, IMPLEMENTED, DECISIONS, STATUS, ROADMAP, `companion/API.md`, `building/API.md` (`set_in`), base API.
3. Full checks, merge `origin/main`, pull request, merge. Then tell the thread "Build the tower in survival": it decides whether the tower uses portals.
4. Live fights: hoglins, zombified piglins, several mobs at once; fix what loses; merge.

## Setting up the live test on another machine
The world and the instance stay on Caine (`D:\mcb\runtime\instances\nether-walk`) and are not in git; nothing in that world is needed, as each
trial makes its own ground. Make an instance with `mclab instance create nether-walk`; in its `config.json` set `companion_port`, `lab_mod: false`,
`companion: {"bot": "default"}` and the seed above; `mclab bootstrap`; in `server.properties` set `enable-rcon=true`, a free `rcon.port` and a
password; build the mod, `mclab mod-install`, start the server, then
`MCLAB_INSTANCE=nether-walk uv run --locked python scripts/check-nether.py --only both_ends,up_tower --trials 3`.
