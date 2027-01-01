# Data retention

`results/` holds working data, not an archive. Git records how the code was. Digests,
summaries and checkpoints record what a run did. Raw event logs are only for the runs
being worked on now. `src/mclab/prune.py` implements this policy, and its module
docstring is the precise contract.

## What is kept

| Data | Kept whole | Reduced to small files | Never touched |
|---|---|---|---|
| Build/gather runs (`results/companion/`) | Per build key: the newest ended run (`--keep N`) and every passing run | Superseded runs keep `digest.json`, `summary.json`, `walkthrough.md`, the final checkpoint and other small files. The digest is written from the log first; a run whose digest fails keeps everything | Runs that may still be going; runs whose id is cited in `docs/`, README or CLAUDE.md |
| Build/gather runs without a build key | — | All heavy files deleted, no digest | Cited runs, active runs |
| Other families (navigation, natural, hills, …) | The newest 3 runs while the family is in use (a run with nothing written inside for 30 days loses that protection), and anything younger than 24 h | Uncited runs lose every `events.*` and `*.sqlite3` file (plus WAL/SHM). Cited runs keep their event log (gzipped) and ledger; their map sqlite is deleted | Small result files |
| Companion-host sessions (`results/companion-host/<run>`) and nested per-bot groups (`companion-host/mcbot2/<run>`, any family's `<sub>/<run>`, one level deep) | Nested groups follow their family's rule (newest 3 stay). Host sessions have **no** newest-3 protection, but a session with any file written in the last 24 h is skipped whole | Idle sessions lose every `events.*` and `*.sqlite3` file (plus WAL/SHM); cited sessions keep their event log | Small files (`progress.json`, ...) |
| Episode ledgers (`results/episodes.sqlite3`, `results/navigation/<run>/episodes.sqlite3`) | Every run, episode and event row | Event payloads over 2 KB of runs older than 7 days become `{"type", "elided_bytes"}` stubs, then the file is vacuumed | — |

**To keep a run's raw logs, cite its run id in a doc.**

A record of every `results/companion/` run stays in the main checkout's `results/run-records/` (one
JSON file of a few KB per run, never pruned): digest, all cases, all settings, name and note. It is
written before a prune takes a run's heavy files, and it outlives the worktree the run was made in
(LAB_OPERATIONS.md "Saved runs"). Records are per computer, not in git.

### Outside `results/` (`runtime/`)

`prune.plan_runtime` is part of every `sweep` (so of `auto` and the host's start sweep):

| Data | Rule |
|---|---|
| `runtime/*.log`, `runtime/instances/<name>/*.log` and their rotated copies (`*.log.1`) | Deleted once not written for 14 days, unless a doc names the file |
| Minecraft `server/logs/`, `server/crash-reports/`, `server/debug/` (lab and every instance) | Files older than 30 days deleted. Config and world data are never matched |
| `server-console.log`, `companion-host.log`, `supervisor.log` | Rotated when opened (`logrotate.rotate`, by the supervisor, the host runner and the launcher): over 20 MB becomes `.1`, three copies kept. A log a live process holds open is left alone and tried at the next start |
| `runtime/**/world-memory/*.sqlite3` | Not touched: persistent map data of a saved world, not a log |

Not covered, by design: `results/launches/` and `results/sessions/` (about 60 MB of
small records), the build/gather "latest", passing and cited runs, and Gradle
`build/` and `.gradle/` folders (overwritten in place, bounded).

## At the source

Runs used to write an episode ledger (`episodes.sqlite3`) beside their event log. Nothing writes one any
more; `prune` still trims the payloads over `recorder.LEDGER_PAYLOAD_MAX` (2 KB) in the old ones to stubs.

`event_log.EventWriter` (schema v2: `last_sequence`, `last_monotonic_ns`, `last_tick`, `repeats`) also deduplicates unchanged consecutive periodic reports in `MERGEABLE` (`policy_sample`, heartbeat `request`/`received`, `observation`, `policy_observation`, `receipt`) per stream when arriving within `QUIET_NS` (1 s), ignoring `VOLATILE` clocks, counters, and timings. Per-tick detail is kept whenever state changes or after a >1 s pause, while idle stretches collapse to one row carrying first/last timestamps, ticks, and repeat count.

**Log level.** A live bot does not need per-tick detail. `MCB_LOG_LEVEL` (`lab` or
`live`) or the bridge's `log_level=` chooses what is written; `live` is the default of the
play host (`mcplay server start`) and leaves out the Java `policy_sample` (89% of the
stored bytes on run `20261218T074000556359Z`), thins the Python `observation` to one per 10 s
and drops the progress-detail kinds, so a run grows by a few percent of what it did.
Lab and arena scripts stay at `lab`, which is everything above. One job
(`log: "lab"`) or one bot (the `log_level` tool) can be raised at runtime. Details and the
volume table: [LOGGING_LEVELS.md](LOGGING_LEVELS.md).

## Automatic prune

`recorder.exclusive_arena` calls `prune.auto()` when every arena session ends: run-build,
run-gather, navigation and natural. `auto` does the following:

1. sweeps the other families and the runtime logs;
2. prunes the oldest **3** superseded build/gather runs (each may need a digest pass over
   its log) and every keyless run. The rest is reported as `deferred` and handled at the
   next session;
3. trims and vacuums the episode ledgers (7-day cutoff).

- A file a live process holds open (Windows `PermissionError`) is skipped with its
  WAL/SHM and counted as `in_use`; `gigabytes` counts only what was freed.
- The companion host runs one `prune.sweep()` in a daemon thread at start
  (`prune.sweep_in_background`), logged as `prune: {...}`. It never runs under pytest.

Opt-outs and manual control:

- `MCLAB_NO_PRUNE=1`: no automatic prune. Tests never prune (`PYTEST_CURRENT_TEST`).
- `uv run --locked python -m mclab.prune`: dry run of the full plan.
- `... --apply [--keep N] [--ledger-days D] [--root DIR]`: full pass, uncapped.
- `uv run --locked mclab runs backfill`: write missing digests ahead of a prune.

## Cleanup of 2026-11-19

The first full `--apply` pass freed 13.13 GB from the other families (1,056 files),
6.2 GB from superseded and keyless build runs, and 46.3 GB from the ledgers. The ledgers
went from 47.67 GB to 1.34 GB: 30 databases, 161,993 payloads stubbed. Separately,
2,707 launch records that pytest had written into `results/launches` were deleted
(docs/LAB_OPERATIONS.md, "Launch records").

| Category (MB) | Before | After |
|---|---:|---:|
| navigation | 36,414 | 7,246 |
| natural | 17,243 | 9,390 |
| companion | 15,702 | 9,785 |
| hills | 4,376 | 881 |
| qualification | 374 | 270 |
| scaffolding | 308 | 74 |
| launches | 118 | 9 |
| execution | 98 | 52 |
| results/episodes.sqlite3 | 16,155 | 559 |
| **results/ total** | **~91,000** | **29,513** |

What remains is mostly the newest navigation runs (one ~6 GB `events.jsonl`), and the
natural and companion runs that the docs cite.

## Cleanup of 2027-01-01

Only the fastest finished run of each kind keeps its raw logs; they are listed in
[BEST_RUNS.md](BEST_RUNS.md), which also protects them from the prune. Every other build, gather and
test run on Caine up to December 30, 2026 lost its event logs, maps and intermediate checkpoints,
the runs cited in other documents included. Their digests, summaries and final checkpoints stay.
Left alone: logs of fights, arena matches and companion sessions, which are not timed, and the
unfinished survival tower.

On the MacBook the event logs of every other run up to December 31 went too (10.8 GB), in all its checkouts;
small files and records stay. Left alone there: companion sessions, and the logs of the tower and the base in
survival until both are finished. The prune of a checkout reads that checkout's own docs, so a worktree
older than this list does not protect its runs yet.
