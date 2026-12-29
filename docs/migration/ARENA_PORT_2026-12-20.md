# Arena port: the six slices (December 20, 2026)

`PLAN_2026-12-19.md` step 2 says the arena moves into the mod in six slices, before any combat expansion. This file
holds the seams: where each piece goes, what the wire looks like after it, and what Python is deleted. Where it disagrees
with an older arena doc, it wins; [ARCHITECTURE.md](../ARCHITECTURE.md) still binds the code. Each slice follows the plan's rules: a fresh
branch off `origin/main`, a parity pass recorded in `FIX_PARITY_MATRIX_2026-12-07.md`, tests first, the Python copy
deleted in the same slice, the live check inside the slice, merged green.

## Where the code goes

- **`mcb-core/arena`** (package `com.vulpine.mcb.core.arena`, depends on `base` and the server's Gson; the empty
  unit landed first so slices 1–3 add packages to it without touching the build files): every arena decision
  that needs no Minecraft type. Kits (catalog, validator, power score, compiler, library store, resolver), roles,
  plans (model, voxel grid, validator), designs (the generators and the lobby), series standings, the lobby menu's
  wording and the lobby state machine. JUnit 5, JaCoCo 80% line minimum per package, aim for 90%.
- **`mcb-body/.../arena`**: the adapters only. Reading requests, touching players, items, blocks, scoreboards and
  dialogs, the file paths the server gives. Existing pure classes there (`ArenaLogic`, `ArenaPlan`, `ArenaRecap`, the
  lobby menu's text pieces) move down into `mcb-core/arena` when a slice touches them, with their verification
  tests turned into JUnit tests.
- **Python keeps** the lab side only: the dashboard (its arena routes become thin proxies to mod ops), the run
  launcher and results files, `arena_scenarios`, `arena_arms`, `arena_roster`, `arena/preview`, `arena_cli`, and a
  thin `arena/client.py` (one method per op, no logic). Nothing in Python decides what a kit holds, what a plan
  looks like, who is ready, what a menu says or how a series stands.

The protocol (`ArenaLogic.PROTOCOL`, `mclab.arena.client.PROTOCOL`, kept equal by a test) goes up once in every slice
that adds or changes an op. Slices built side by side each raise it by one from `main`; whichever merges second
takes the next number.

## Slice 1: kits and roles

Python today: `arena_kits.py` (catalog, `validate_kit`, `score_kit`, `compile_kit`, `catalog_metadata`, `KitLibrary`
over `runtime/arena-kits.json`, `resolve_match_kits` over five modes, `roll_respawn_kit`) and `arena_roles.py`
(vanguard / striker / medic, presets in `arenas/kits/`). Java today: `KitPolicy` (the survival-legal checks again,
with looser caps), `PlayerKit`, `TrialLogic.Give`.

After:

- `core.arena.kit`: one catalog (items, enchantments with applicability, max levels and conflict groups, combat
  potions), one validator with two named limits (a **library kit** made by a person: four weapons, six potions, and
  the rest of today's library caps; a **give list** from a role preset or a trial: today's `KitPolicy` caps), the
  power score, the compiler to give entries, the store (atomic JSON, built-in starter classes read-only), and the
  resolver (uniform, per team, class picker, everyone random, random shared; seeded, recorded per player) with the
  respawn reroll. `KitPolicy` folds into it; there is one table.
- Roles: the three roles and their presets live in the mod (the preset files ship as mod resources, copied from
  `arenas/kits/` by the build, so the repo keeps one copy of the data).
- The store file stays where the kits are today: the supervisor passes `-Dmcb.arena.kits=<repo>/runtime/arena-kits.json`
  to every instance, so no saved kit is lost and none is copied.
- Ops: `arena_kits {action: list | get | catalog | check | create | update | delete | duplicate, ...}`. `arena_start`
  and `arena_kit` take `kits: {mode, kit?, team_kits?, player_choices?, pool?, reroll_on_respawn?}` and
  `roles: {preset?, players: {name: role}}`: the mod resolves, dresses everyone in one step and reports the
  assignment (kit per player, seed, pool) in the match status and the match events. A reroll on respawn happens in
  `ArenaRespawns` when the player comes back, not in a polling loop.
- Deleted: `arena_kits.py`, `arena_roles.py`, their tests, the lobby's kit resolution and the hunt's
  `respawn_kit_roller` / `_sync_human_respawns`. The dashboard's `/api/kits*` routes call `arena_kits` on the arena
  server; with it down they answer 503 with the reason.
- Live check: on the arena server, make a custom enchanted kit in the dashboard and see an illegal one refused with
  the mod's reason; a match with `everyone_random` and reroll on respawn shows the rolled kits in the status, and a
  respawned player comes back in a new kit. A role preset dresses a bot.

### Slice 1 as built (protocol 11, checked live Dec 20)

Where it went: `mcb-core/arena` package `kit` (catalog, validator, power score, compiler, library store, resolver,
roles, plan; 27 classes), `mcb-body` `arena/ArenaKits` (the op and the plan), `ArenaMatch` (dressing at start, the
reroll when a player returns, `kits` and `kit_rerolls` in the status), `body/KitGive` and `PlayerKit.ofGive`
(`KitPolicy` is deleted). Python: `arena/client.py` (`arena_kits` helpers), `arena_kit_api` (dashboard routes),
`arena_kit_directory` (lobby), the lobby and hunt send `kits` / `roles`.

Decisions made while building:

- **Three limit profiles, one table.** `LIBRARY`, `GIVE_LIST` (the old `KitPolicy`) and `ROLE_PRESET`. The shipped
  raid medic (192 arrows, 17 potions) broke the give-list caps for humans and passed for bots; a preset is trusted
  data, so it keeps the per-entry stack limit and no aggregate caps. Spear enchantments are legal.
- **RNG is SplitMix64**, a respawn reroll seeds from SHA-256 of `seed:player:index` (index = respawns used + 1). The
  same `seed` reproduces a match; Python's generator is not reproduced. `seed` is optional; a negative one is
  `invalid_seed`.
- **Role presets by bundled name only**, never a path. `clone_and_tweak` is `arena_kits action=duplicate` with an
  optional `tweak`.
- **Validate everything first, dress once.** `arena_start` resolves and validates every kit and role before any
  player moves (`invalid_kit` carries `issues`), then dresses humans and bots together after placement and before
  the start snapshots, so a refused kit leaves the arena untouched.
- **The reroll runs where the return is handled** (`ArenaMatch`, not a separate `ArenaRespawns` class; none exists
  yet): bots and humans alike. A failed reroll logs and restores the match-start snapshot rather than leaving the
  player naked.
- **No Python fallback.** With the arena server down `/api/kits*` answers 503 `arena_unavailable`, and the lobby
  shows no kits instead of a stale list. The lobby no longer rolls kits: it hands the mod the choices.
- **The hunt** skips its own pre-dress and re-kit for any player the mod dresses (everyone when `kits` is set, else
  the role holders) and records the mod's assignment from the start reply, with `respawn_rerolls` from the status.
  It still re-issues `attack` after a bot's return. The legacy `kit` (the trial op's give) remains for players the
  mod does not dress.

Open: the lobby's per-kit tooltips call `arena_kits list` (cached 2 s); a list of hundreds of kits would want a
paged op. The UI's kit builder still carries its own client-side catalog and checks (`ui/src/kits.ts`), which the
mod's `check` backs on save.

## Slice 2: designs and plans

Python today: `arena/plan.py` (plan model, `voxelize`, `flood`, `reach_graph`, `light_levels`, `validate`, the
ravager check) and `arena/designs.py` (`Builder`, vault, duel, hall, crossroads, crash site, the lobby and its six
stations, `LOBBY_VERSION`), `arena/world.py` (lobby at spawn, slots east of it), the plan JSON files in `arenas/`.
Java today: `ArenaPlan` (parse and bounds checks), `ArenaLobbyStations` (mirrors the Python stations, a test keeps
them equal).

After:

- `core.arena.plan`: the plan model and the one validator (structure, markers, capacity, sealing, roofs, light,
  reach for a player and a ravager, spawn distance). `core.arena.design`: the builder and the generators, the lobby
  and its stations (`ArenaLobbyStations` reads them; the mirror test goes away).
- Ops: `arena_build {design: NAME, params?, at?}` builds a generated plan; a plan file is still accepted for
  experiments, and both go through the same validator. `arena_plan {design, params?}` returns the plan and its
  problems (the CLI's `mcplay arena plan` and `preview` use it).
- The arena world: the mod builds the lobby at spawn on server start when the world has none or an older version,
  sets the spawn and places a requested arena in the first free slot (today's `world.prepare`, `ensure_lobby`,
  `slot_origin`). The companion host's `companion.spawn: "lobby"` path then only reads the spawn.
- `arenas/*.json` become generated files (a Gradle task writes them from the designs) or go away if nothing reads
  them after the CLI moves to `arena_plan`; the slice decides from the callers.
- Deleted: `plan.py`, `designs.py`, `world.py`, their tests and the station mirror test.
- Live check: on a fresh arena world the lobby appears at spawn on start; build each of the five designs at a slot
  and start a waves match on vault and a teams match on crossroads.

**Built (Dec 20, branch `arena/slice2-plans`, live check pending).** Decisions the slice made:

- `arenas/*.json` stay as committed **generated** files: `play_runs` (arena help) and `arena_lobby.load_maps` read them
  offline. `gradlew -p mcb-core :arena:generateArenaPlans` writes them from `DesignFiles`; `DesignFilesTest` fails on
  drift. They carry a `description`.
- A plan file may omit its cell like a design and takes the first free slot; the validator runs on both.
- `mcplay arena plan` asks the mod (`arena_plan`); it writes plan JSON only with `--out` and never over `arenas/`.
- The lobby version file is `mcb_arena_lobby.json` in the world folder (the old Python file in the instance runtime
  folder is ignored); a world with the old Python-built lobby has it cleared and rebuilt once.
- Goldens (`mcb-core/golden/arena`) were recorded from Python at `8d1704ae`; Java matched every case on the first run.
  The generator is deleted (its imports are gone); git history keeps it.
- Parity row: `docs/migration/FIX_PARITY_MATRIX_2026-12-07.md` #59.

## Slice 3: standings and series totals

Python today: `arena/standings.py` (`player_totals`, `fit`, `series_board`, `series_recap`), fed by the hunt's
series record and sent with `arena_board` / `arena_recap`. Java today: `ArenaLogic.matchBoard` / `fit`, `ArenaRecap`.

After: the mod keeps the series. `arena_start`'s `series` becomes `{id, match, of}`; the mod adds each finished
match of a series to its record (it already has the tallies), draws the series board between matches and the
final standings at the end, and reports the series in `arena_status`. One `fit` for both boards. `arena_board` and
`arena_recap` stay only if a caller still needs a free-form board after the slice (the slice checks); otherwise they
go. Deleted: `standings.py` and the hunt's board and recap calls. Live check: a three-match duel series shows the
series board between matches and the final standings in chat.

**Done and checked live (protocol 12; series `20261221T011815Z`).** Decisions:
- The pure part is `mcb-core/arena` (`core.arena.standings`: records, `Fit`, `Palette`, `MatchBoard`, `Recap`,
  `SeriesRecord`, `SeriesBoard`, `SeriesStandings`), no Minecraft types, 80% line gate (100% held). `ArenaLogic` and
  `ArenaRecap` keep only what touches the game.
- `arena_board` stayed: the lobby's sidebar (`arena_lobby.board_rows`, the menu publisher, the ingress) still sends it,
  so the "free-form board" caller exists. It takes `sections` (head + members) so there is exactly one `fit`, the
  mod's. `arena_recap` went: the hunt was its only caller. (Slice 4 took `arena_board` out too.)
- The series is keyed by the id the hunt sends (its results file's UTC stamp). A `match` above 1 continues the
  record under that id; a different `of` or mode under one id is `bad_request`; match 1 starts a fresh record.
- The series board shows 5 s after a match ends (the match's own final board is read first) and only when `of` > 1;
  the next match's start takes it down. The final table goes to chat when the series is finished or a series match
  ended `stopped`.
- Totals come from the tallies the mod already keeps (`Tally.stats()`); Python's `summary.players` is the mod's
  report, not a recomputation.
- Open: a series that Python abandons mid-way (a human or bot not ready for the next match) draws no final table;
  the mod cannot tell it from a pause. A timeout or an explicit `arena_stop` of the series would close it.

## Slice 4: the lobby menu's wording

Python today: `arena_lobby_menu.py` builds every dialog, sign and the floating board from the lobby's state and
sends them with `arena_lobby_view`. Java today: `ArenaLobbyMenu` / `ArenaLobbyDialogs` draw what they are sent.

After: the wording moves to `core.arena.lobby` and is drawn from a lobby state object. Until slice 5 the Python
lobby sends that state (`arena_lobby_view {state}`); after slice 5 the mod reads its own. Deleted:
`arena_lobby_menu.py` and its tests. Live check: an inspection on the arena server that the owner joins, opening
each screen (home, settings pickers, kits, teams, results) before the slice merges.

**Done and checked live (protocol 13).** Decisions:
- `arena_lobby_view` carries `ArenaLobby.snapshot()` whole; `LobbyState` parses the fields the mod draws. What happens
  to players (results open, menus close, gear goes, the ready-again title) is worked out from the change between two
  states (`LobbyEvents`).
- The settings draft lives in the mod (`LobbyDesk`, `SettingsDraft`); only Save goes to the lobby.
- The live check ran on an offline copy of the arena server with two scripted clients, since no signed-in account was
  at hand; the owner saw the screenshots. Nine faults found and fixed: parity row 67.
- The end of a match respawns its dead players in the mod, and whoever joins in a match arena without a match there
  goes to the lobby.

## Slice 5: the lobby state machine

Python today: `arena_lobby.py` (the shared lobby: seats, host, settings drafts, ready check and countdown,
revisions, rematch, late joiners, bots requested vs connected), hosted in the companion host and the dashboard.

After: the state machine is `core.arena.lobby.Lobby`, ticked by the mod and fed by player clicks, chat and stations
directly. The dashboard's `/api/lobby*` routes are a proxy to an `arena_lobby {action, ...}` op. Bots for a seat
are still put in through the companion fleet: the mod asks for them with an event the host answers (the host keeps
starting processes; the mod decides). Deleted: `arena_lobby.py`, its tests, the host's and ingress's lobby wiring.
Live check: two clients make a game on crossroads with the dashboard closed, ready, play, rematch.

**Done (protocol 14).** Decisions:
- One op, `arena_lobby {do: state | act | fleet | complete | fail}`, with the exchange described in
  [ARENA_RUNTIME.md](../ARENA_RUNTIME.md#the-lobby). It is a report and an answer, not an event per bot: orders repeat until the
  host says they are done, so a lost event or a restarted host can't leave a seat "Connecting".
- The state is kept in memory for the server's life. Python kept a file and threw it away whenever the server's
  launch id changed, which came to the same thing.
- The rules were replayed, not re-derived: 4,517 recorded steps of the Python lobby, state and answer after each
  (`golden/arena/lobby_rules.json.gz`, `LobbyRulesGoldenTest`).
- The wave presets (`arenas/waves`) ship in the mod like the starter kits.
- The match itself was still run by `arena_hunt.py`, called by `arena_lobby_match.play` in the companion host, until
  slice 6. The companion host went on asking for the series until December 28 (protocol 16), when the mod took that over
  and `complete`, `fail` and `arena_lobby_match.py` went.

Known from slice 4: the results' "Length" is Python's wall clock around the match (20s for a match of 0:17), so the
recap takes the match's own `duration_ticks`; the lobby must keep following its bots while it waits (a bot that comes
late starts the countdown); `Ben picked kit tank.` names the kit by id.

## Slice 6: the match driver (done)

Python before: `arena_hunt.py` and `scripts/arena-hunt.py` (series loop, dress, wait for ready, start, set bots
hunting, sample once a second, end, write results).

After: the mod runs the series (`arena_series {arena, mode, roster, kits, roles, waves, matches, ready_timeout}`):
ready wait, kits, start, bots' attack jobs (Java `AttackJob` already hunts), the end of each match and the next.
The results file stays a lab artifact: a thin Python runner starts the series and writes what the mod's events
and final status say. Deleted: `arena_hunt.py` and its sampling, ready wait and bot wiring; the script becomes the
thin runner. Live check: a PvE raid on vault with two bots and a 2v2 PvP series on crossroads, each read from its
results file.

As built:

- Protocol 15, `arena_series {do: start | status | stop | hunting}`; the contract is in
  [ARENA_RUNTIME.md](../ARENA_RUNTIME.md#series). Rows and notes are read by number from `status`, so a slow or
  restarted reader loses nothing while the server is up.
- `core.arena.series` replays recorded Python rows and summaries (`golden/arena/series_rows.json.gz`, `SeriesGoldenTest`).
- Every start is a series: the dashboard, `scripts/arena-hunt.py` and `mcplay arena start` (`mclab.arena_series`, 350
  lines for 1,240), and lobby matches (in the mod since December 28).
- The companion host takes up attack jobs the mod started itself, and its team captain follows the match by asking
  the mod (`arena_match_follower.py`) in place of `POST /teams/match-snapshot`.
- The length is the match's own ticks, as slice 4 asked.
- `arena_stop` ends the arena's series, also one that is waiting.
- Checked live on December 21; the runs and the faults they found are in
  [IMPLEMENTED.md](../IMPLEMENTED.md) and parity rows 70-74.

## Order and parallel work

Slices 1, 2 and 3 do not touch each other's Python and can run side by side. Slice 4 waits for 1 (kit names and
power in the menus) and 3 (the results screen). Slice 5 waits for 4, slice 6 for 1, 3 and 5. Live checks run one at
a time on the arena server, and Java changes are installed with the server stopped (`scripts/build-mod.ps1`, then
`mcarena mod-install`).
