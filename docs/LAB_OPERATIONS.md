# Lab operations

How an agent (or a person) runs the MCB lab: what each action costs, what to run before
a live run, how to wait, and how to keep a world for inspection. The step-by-step
versions are in the skills under `.claude/skills/` (`mcb-lab-run`, `mcb-qualify`,
`mcb-log-query`, `mcb-planner-ab`).

## Keep the world for inspection

`scripts/run-build.py ... --inspect` builds as usual, then holds the session:

- the script prints `INSPECT <run folder>`;
- `progress.json` reads `stage: inspection`;
- the world is joinable at `127.0.0.1:25575`.

The hold lasts until `<run folder>/STOP` exists. Creating STOP restores (wipes) the arena,
so it is created only once the person inspecting says they are done: the agent running
the session creates it when told in chat (the lab page has no stop button for this yet). `--resume <checkpoint> --stage` shows a saved
attempt without building (`--preview` adds a reference copy beside it;
docs/BUILD_DEBUGGING.md). "Run it and let me know so I can take a look" always means
`--inspect`.

## Stage labs: start or stop a build in the middle

A whole supplied house-large build takes 40–50 minutes. Its three parts can be run alone:

| Lab | Command (with the usual `--start ... --seed ... --build ...`) |
|---|---|
| Site only: clear, level, fill | `--supply --until site` |
| Structure only, from a cleared site | `--from site_ready --until structure` |
| The rest of the build, from a cleared site | `--from site_ready` |
| Details only, from a finished structure | `--from structure_done` |
| One storey band of a storeys build | `--from band_1 --until band_2 --order storeys` |
| Show a saved stage, no build | `--from <stage> --stage` |

**Several bots, no coordination (baseline).** `--bots N [--max-minutes M]` runs today's unmodified build for N bodies at once in the same world, same template, site and chests (`src/mclab/multi_build.py`). Extra bodies spawn beside the start with only the tools (the lab kit has no body of its own, so bot 1's bridge hands them over by name); materials stay in the chests. `build.json` gets `bots` (per bot) and `multi`; the build key gains `+bots=N`. A fleet's map-admission wait is raised to 60 s (one process, N lanes).

House-large stage library state (Nov 22): `site_ready` comes from site lab
20261122T151804484862Z (b02b1a2). `structure_done` was refreshed by storeys structure
lab 20261122T224723178689Z (532e0d4, clean cleanup); earlier details labs
(20261122T212004328372Z, 20261122T215704799669Z, 20261122T220712351331Z on 7e34f1b,
and 20261122T222920754771Z, 20261122T223831364743Z on 532e0d4) ran from the previous
zones `structure_done` (20261122T185137031693Z) that had 23 scaffolding standing and
took them all down. `band_0`..`band_3` were refreshed by 20261122T224723178689Z
(`band_4`..`band_6` from 20261122T182906280327Z). Typical times on 532e0d4: site lab
about 8:30, structure lab ~20 min, details lab ~7:35.

A storeys build (`--order storeys`) also saves `band_N` once the structure of storey
bands 0..N (`build_plan.storey_bands`: each floor is a band, the walls between floors go
up in bands of three layers) is in. Details and doors don't count towards a band. The
stages rank `site_ready` < `band_0` < `band_1` < … < `structure_done`, and a lab must end
after the stage it starts from. A `band_N` milestone needs `--order storeys`, but a zones
build may start from a band stage. house-large's bands, with their structure cells:
the ground floor `band_0` (173), walls y+1..3 `band_1` (195), the upper floor `band_2`
(178), walls y+5..7 `band_3` (206), y+8..10 `band_4` (279), y+11..13 `band_5` (88). Its
top layer, `band_6`, holds details only.

Every build run saves a stage snapshot when it reaches `site_ready` (site cleared and
level, no house block yet) or `structure_done` (only details and doors left). The snapshot
covers the whole site box (footprint plus margin, 8 below the ground to 4 above the
template), the inventory and the chests with what they still hold. It goes to
`<run>/checkpoints/<stage>.json` and to the stage library,
`results/stages/<build key>/<stage>.json`. The newest one wins, and it records the run and
commit it came from. `--from` restores that snapshot into a fresh copy of the seed's world
(cells, chests and inventory, a few seconds), then reads the chests and builds as a
supply run would. A run from a stage doesn't save that stage again.

A stage belongs to one build file, start and seed. If the build file changes, `--from`
refuses the stage until a new one is saved. A `--from` / `--until` run has its own
build key (`...#seed+from=site_ready+until=structure`), so `mclab runs` never compares
a part with a whole build. An `--until` run passes when it reaches its milestone with the
stage saved. It has no empty-diff row, because the rest is unbuilt on purpose. Pruning
never touches `results/stages/`.

`--resume <checkpoint>` is different: it uses a numbered or final checkpoint, which holds
the template's cells and the inventory but no chests, and it runs the build alone.

## Several servers at once

One lab server per thread, so recording threads stop waiting on each other. Every extra server is a named
instance: its own world, installed mods, ports, pid and lock files, and logs under
`<shared runtime>/instances/<name>`. All worktrees share one runtime (Carpet jar, JDK, Gradle cache) from
the main checkout, so a fresh worktree builds with no setup; set `MCLAB_SHARED_RUNTIME` to move it.
The default `lab` server (`D:\mcb\runtime`, port 25575) is untouched; never stop or reinstall it for this.

```powershell
uv run --locked mclab instance create <name>      # picks free game/bridge/lab/supervisor ports, 3 GB heap
$env:MCLAB_INSTANCE = '<name>'                    # every mclab command and script below follows this
uv run --locked mclab bootstrap                   # world and server files (flat lab world)
scripts/build-mod.ps1                             # in your worktree, only when the Java changed
uv run --locked mclab mod-install                 # installs YOUR worktree's build into this instance only
Start-Process uv -ArgumentList 'run','--locked','mclab','server','start','--accept-eula' -WindowStyle Hidden
uv run --locked mclab server status               # wait for "running"
uv run --locked python scripts/record-move.py --only walk sprint   # records on this instance's server
uv run --locked mclab server stop
uv run --locked mclab instance remove <name>      # deletes the instance (refuses while running)
```

`mclab instance list` shows every instance with its ports and state. Each instance installs from its own
worktree's `build/libs`, so two servers can run different mod builds. Recordings and launch records get
a fresh folder even when two start in the same clock tick. Each server resident-sets about 2 GB with the
3 GB heap, so how many fit depends on the free memory at the time (Caine has 63 GB but is often down to a few GB free): check free memory first, and start with two extra servers.

The dashboard follows one arena server for its live arena panel: set `MCLAB_ARENA_INSTANCE=<instance>` before starting it (default `arena`). After a Java change built with `gradlew assemble` (jars only), stop the instance's server, run `mclab mod-install`, then start it again.

A long build in survival on a server of its own: `scripts/live-build.py --survival --along x --feet X Y Z`. Each bot gets iron tools, food,
scaffolding and its share of the materials in full shulker boxes, in a row along x or z from `--feet`; nothing is given after that. Give the
instance room for the crew (`max-players`) and heap for a wide site (5 GB for the mansion with ten bots). Stop the script with Ctrl-C and go on with
`--go-on <job>`. A build that ended with cells left is taken up by the same bots, with what they still carry and the boxes on the
site, by `--again <job>`. The finished world stays up until you stop its server.

## Saved runs

Every run on this computer keeps a small record in `results/run-records/<run>.json` of the main
checkout, whichever worktree it ran in, so it can be compared after its folder or its worktree is
gone (`src/mclab/run_records.py`). Nothing has to be done for it: a run is recorded when it ends,
before a prune or a session delete, and each `mclab runs` command looks for new and changed runs of
all checkouts first. A killed or crashed run is recorded as what it is.

```powershell
uv run --locked mclab runs list                      # newest first (--last 0: all)
uv run --locked mclab runs find house-large 3 bots   # every word must be there
uv run --locked mclab runs save last --name "before the fix" --note "stalls at the roof"
uv run --locked mclab runs compare last              # against the run of the same task before it
uv run --locked mclab runs compare "before the fix" 1229-165236
```

A run is named by its id or part of it (`1229-165236`, UTC), its name, or `last`. `compare` shows
what was set differently first, then results, times and cases, against the first run. It refuses runs
of different tasks unless given `--anyway`; the crew's size is a setting, not a task. Better and worse
are marked from 10% on, and only when every run passed. "not recorded" is never 0. `save RUN --deep`
reads the event log for the standstills. Runs from before December 30 made by `live-build.py` and the
check scripts did not record what they were started with: their task is guessed from their cases, or
unknown. `results_folder()` in `scripts/live_common.py` now writes it to `<run>/origin.json`.
The lab page has the same under **History & builds**, **Saved runs**.

## Action catalog

| Action | Command | Typical duration |
|---|---|---|
| Server status / start / stop | `uv run --locked mclab server status\|start\|stop` | seconds; start ≈ 1 min |
| Build the mod | `scripts/build-mod.ps1` (builds and checks `mcb-core` first, then `mcb-body` and `mcb-lab`; one core unit offline: `mcb-core/gradlew.bat -p mcb-core :<unit>:check`; sets `JAVA_HOME=runtime/toolchains/jdk`, `GRADLE_USER_HOME=runtime/gradle-cache`) | 1–3 min |
| Install the mod | `uv run --locked mclab mod-install` (server stopped; the mod's source hash counts `mcb-core` sources). **With no `MCLAB_INSTANCE` it installs into the default instance, not the play server**: use `MCLAB_INSTANCE=play uv run --locked mclab mod-install` for `mcplay`, or you will test an old jar | seconds |
| Unit tests | `rtk test uv run --locked pytest -q` | ~2.5 min full |
| GameTests (redstone and what it moves, in the real game, no server needed) | `mcb-lab/gradlew -p mcb-lab runGametest [-Ptests=<name>]`, with `JAVA_HOME` and `GRADLE_USER_HOME` as for the build; part of the `mcb-lab` build. Report: `mcb-lab/build/gametest/report.xml` | seconds |
| One check script | `scripts/check-*.py` | 0.3–2 min |
| Qualify (one command) | `uv run --locked mclab qual [--fast] [--only …] [--keep-all]` or `scripts/qualify.ps1` | 1–2 h full |
| Battery | `scripts/run-battery.py [--out results/battery/<stamp>] [--only …] [--keep-all] [--list]` | 1–15 min per check, 1–2 h full |
| Build / gather run | `scripts/run-build.py`, `scripts/run-gather.py` | median 8 min, p90 64 min, max ~90 min |
| Attempts per build key | `uv run --locked mclab runs [KEY] [--last N] [--json]` | seconds |
| Saved runs of every checkout | `uv run --locked mclab runs list`, `find WORDS`, `save RUN --name N --note T`, `compare RUN [RUN ...]`, `show RUN` (see "Saved runs") | under a second |
| Full data prune | `uv run --locked python -m mclab.prune [--apply]` | minutes (ledger VACUUM) |

Battery checks (`--list` prints each command): wading, wading-trapped, vine-escape, scaffold,
scaffold-challenges, hill-default, hill-restricted, roof, hill-water, hill-ladder, leaps, animals,
natural-ops, site-fill (`run-build.py --until site`), iron-xray, iron-mine, iron-raw,
small-house and the gather-job-* cases.

The reference large build is `tests/fixtures/schematics/house-large.build.json`, key
`build:house-large@-158,76,172#31415926` (`--start -158 76 172 --seed 31415926 --supply`). Up to Minecraft 26.3 it was `--start -24 64 56`;
26.4 made a hillside there, so times from before cannot be compared with times from after. A start that is not on the ground is refused.
`--scaffolding 0` gives a run no scaffolding at all, only a stack of dirt in the first chest: `two-pillars` is the build to check pillars with.
`--disturb SEED` meddles with a live build as a careless person would: every 8 seconds a block goes missing, turns into cobblestone,
or cobblestone appears where air belongs, away from the bodies, until 40 are done or nine tenths stand. The chests hold the spares, the
edits are in `<run>/disturbed.json`, and the build has to end with every block right. The simulator does the same in `MeddledHouseTest`.
`scripts/check-build-together.py` gives the orders of a shared build as chat does: build with a helper, a third bot sent to the roof, the
first one stopped, and what the bots say.
`scripts/check-base-chests.py` has a companion store coal in a base whose only chest is full, from a vein it can only remember.

## Qualifier ladder

| Level | Content | When |
|---|---|---|
| Q0 | ruff + tests of the touched modules (plus `compileJava` / ui typecheck if touched) | every edit loop |
| Q1 | full pytest, ruff, gradle build / ui test+build if touched | before any live run and before commit |
| Q2 | battery subset from the path map | fast subset before runs > ~15 min; full before merge, overnight runs, after mod-install |
| Q3 | iron-*, small-house, scaffold-challenges, long gather-job-* | the experiment itself, not a gate |

`mclab qual` runs every check back to back (restarting the server first) and ends with
a table plus `QUAL: N PASS, M FAIL, K UNSURE`; exit 0 only if all PASS. `--fast` skips
iron-*, small-house, scaffold-challenges and the long gather-job-* cases. Output goes to
`results/battery/<UTC stamp>/` (`SUMMARY.md`, `summary.json` with verdict, seconds and
kept/discarded per check). A clean pass (no standstill, no search-cap finding, under 75 %
of its timeout) has its log and run folder deleted, except a run id cited in `docs/`;
FAIL, UNSURE and anything that looked bad keeps its log and folder. `--keep-all` keeps
everything.

Path map (touched path → Q2 fast subset):

- `mcb-body/**`, `mcb-core/**`, `companion_body.py`, `companion_session.py`,
  `jobs_client.py`, `bridge.py` → hill-default, hill-water, hill-ladder, leaps, wading,
  wading-trapped, scaffold
- `gather_*` → natural-ops, animals
- `build_*.py`, `multi_build*.py`, `scripts/run-build.py`, `mcb-core/building/**`,
  `mcb-core/supply/**` → scaffold, site-fill
- `dashboard*`, `ui/**` → Q1 only
- `mcb-lab/**` → full Q2 plus `scripts/check-natural-reporting.py`

Q4 (the October gate requalify: `mclab body qualify`, `mclab course reset-check`,
`execution-check`) was deleted with the course harness on Dec 19, 2026.

A live run without its Q2 is **diagnostic**: report it as such and do not count it as
evidence. The lab refuses bodies after 32 qualification spawns; restart the server
between long Q2 sets.

## Waiting and watching

- Start long work as a background task and end the turn; the harness wakes the agent when
  it exits. No sleep/poll loops, no Monitor busy-waits.
- With `--inspect` the task does not exit after the build; watch for the `INSPECT` line or
  `progress.json` `stage == "inspection"`.
- Progress: `progress.json` (`stage`, `done/total`, `updated_at`). A run whose
  `updated_at` keeps moving is progressing; never stop it. Standing still ≥ 5 s is
  normal only while breaking, placing or crafting.
- Live tail: `scripts/analysis/watch_digest.py <run> --seconds 120`.
- Read `/state`, never poll `/policy` (a served terrain batch is not resent).
- One live job at a time; check `results/sessions/*/session.json` and the newest
  `progress.json` before starting.

## Log level

The event log is verbose in the lab and lean on the play host (the table of what each
level keeps is in [LOGGING_LEVELS.md](LOGGING_LEVELS.md)). A level only changes what is
logged, never what a bot does.

- **Lab and arena scripts** (`run-build.py`, `run-gather.py`, `check-*`): `lab`, full detail.
  `MCB_LOG_LEVEL=live` runs one lean; it is read when the bridge opens.
- **Play host** (`mcplay server start`, the `mcb-fleet` MCP server): `live`. Start it with
  `MCB_LOG_LEVEL=lab` to log everything for a session.
- **One job at full detail, no restart**: pass `log: "lab"` to `goto`, `follow`, `gather`,
  `build` or `attack` (MCP, API, chat command). The bot is at `lab` for that job and
  back at its own level when it ends.
- **One bot**: `log_level` (MCP tool, or `POST /call` with `{"intent": "log_level", "args": {...}}`) with `level: "lab"` or `"live"`;
  with no `level` it reads the current one. Works while a job runs.

After a debugging session, read the run's rows with `python -m mclab.event_log` as usual;
a `live` run has no `policy_sample` rows and one `observation` per 10 s.

## Launch records

Every dashboard/CLI launch writes `results/launches/<stamp>/`. Tests write theirs to
their tmp folder (`tests/conftest.py` patches `mclab.run_launch.LAUNCHES`). Until
2026-11-19 they leaked into the real folder: 2,707 of 2,904 records (1,871 of the 1,976
"failed") came from pytest and were deleted. The remaining failures are real
(build/gather checks failed, companion `RuntimeError`, nonzero exits).
