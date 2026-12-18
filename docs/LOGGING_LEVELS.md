# Logging levels (`live` and `lab`)

The event log (`<run>/events.sqlite3`) is deliberately verbose so a lab run can be dug
into. A bot that plays live for hours does not need that. One setting, the **log level**,
chooses how much is written. It changes what is logged, never what a bot does.

## What dominated the volume

Measured on run `20261218T074000556359Z` (3 bots, one build; 22,377 rows, 217 MB raw,
59 MB stored):

| type / kind | rows | raw MB | stored MB | share of stored |
|---|---:|---:|---:|---:|
| `server_event` / `policy_sample` (Java, one per body per tick) | 12,775 | 201.1 | 52.8 | 89.1% |
| `observation` (Python, the `/state` poll, each new tick) | 2,257 | 11.3 | 4.5 | 7.6% |
| `server_event` / `route_progress` | 1,636 | 0.6 | 0.4 | 0.7% |
| `server_event` / `place_block_done` | 608 | 1.1 | 0.4 | 0.7% |
| `python_silence` | 1,179 | 0.2 | 0.1 | 0.2% |
| every other kind (about 40) | 3,922 | 2.6 | 0.6 | 1.7% |

Two sources are 97% of the bytes: the Java per-tick `policy_sample` (`BodyRuntime.
updatePolicySnapshotLocked`) and the Python per-tick `observation` (`Bridge.state`).
Both are only ever read by analysis tools (`scripts/analysis/*`) and by the dashboard,
which needs just the newest `observation`.

## Design

Two levels, one name each, in `mclab.log_level` (Python) and
`com.vulpine.mcb.core.log.LogLevel` (Java, `mcb-core/base`):

| | `lab` (default) | `live` |
|---|---|---|
| `policy_sample` (Java emits, Python writes) | every tick | **not built, not emitted** |
| `observation` | every new tick | at most one per `OBSERVATION_EVERY_S` (10 s) per bot |
| progress detail events: `route_progress`, `step_progress`, `dig_packet`, `native_step_confirmed`, `job_foreign`, `job_idle` | written | not written |
| job lifecycle, `*_done`, `*_failed`, `rejected`, `walk_finished`, plan and route results, chat, `body_died`, `defense*`, `event_gap`, errors, `python_silence`, requests, receipts, `region_dump_*` | written | written |

**Filtering at the source.** Java's `BodyRuntime` skips building and emitting the
`policy_sample` (the biggest object per tick, and it also fills the 2048-event ring, so
a quiet ring means fewer `event_gap`s). Python's `Bridge.record` drops the rest before
anything is queued or serialized. What a bot *reads* (`bridge.events`, `bridge.samples`,
the Java ring) is not touched, so acknowledgements, stall detection, `/mcb status` and
the job progress all see what they saw before: Java drops only `policy_sample`, which
nothing in `src/` reads; the other detail kinds stay in the ring and are filtered only
when written.

**Where the level is set** (first that applies):

1. an explicit `log_level=` argument (`Bridge(...)`, `RecordedBridge(...)`, `open_bridge`);
2. the environment variable `MCB_LOG_LEVEL` (`live` or `lab`), read when a bridge opens;
3. the caller's default: **`lab`** for `Bridge`, `RecordedBridge`, `open_bridge` and so
   every lab/arena script (`run-build.py`, `run-gather.py`, `check-*`); **`live`** for
   the companion host (`companion_session.open_host_bridge`, the `mcplay server start`
   host).

So `MCB_LOG_LEVEL=lab uv run --env-file .env --locked mcplay server start` plays live
with full detail, and `MCB_LOG_LEVEL=live` runs a lab script lean.

The bridge sends its level in `spawn` (`log_level`), so the Java body matches from its
first tick. A body with no level in its spawn (an old client) is `lab`.

**Raising one job or one bot at runtime, no restart:**

- *one job*: any job tool (`goto`, `follow`, `gather`, `build`, `attack`) takes
  `log: "lab"`. The host raises the bot to `lab` while that job runs and puts the level
  back when it ends, however it ends.
- *one bot*: the `log_level` tool (MCP, API, `Session`) with `level: "lab"` (or `"live"`)
  changes that bot until changed again; with no argument it reads the level. It sends
  the `log_level` body op, which Java applies on the server thread; `log_level` is a
  job-safe op, so it works while a job runs.

Levels are per bot (each bot has its own bridge and its own `events.sqlite3`), so one
bot's debugging does not make the others verbose.

## Not in scope

Abilities and bot behavior are the same at both levels: `stream`, the awareness sensor,
`policy_snapshot` and `/state` are untouched (the sensor runs whether or not a sample is
logged). A level cannot be used to switch an ability on or off.
