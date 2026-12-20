# Development awareness modes (retired Dec 19, 2026)

> **History only.** Chunk D2 deleted every preset below (`legacy`, `visible`, `chunk`,
> `sections`), the `mclab awareness` CLI, `awareness_check`, `sensor_check`,
> `AwarenessSensor`/`AwarenessVolume` and the `visible_blocks` map. There is one
> awareness now, schema 2: see [BRIDGE_PROTOCOL.md](BRIDGE_PROTOCOL.md) "Policy
> observation and recording" and [RUN_CONFIG.md](RUN_CONFIG.md).

Implemented October 26, 2026 as the first awareness sprint increment. Companion
sessions use the `sections` preset (run config `body.awareness`); the
natural-terrain controller the other modes were built for is deleted. Existing scored
C1 profiles still require the frozen legacy sensor.

[Verification evidence](AWARENESS_MODES_PROOF.json) records 15 native awareness
checks, the original sensor checks, one short flat-route integration run per mode,
and source-bound legacy reset/evaluator requalification. This is development
capability evidence, not a new natural-terrain performance result.

| Preset | Terrain access | Default reach |
| --- | --- | --- |
| `legacy` | 360-degree, eye-to-surface occlusion | 8 blocks horizontally, 4 vertically |
| `visible` | Same occlusion rules, configurable larger box | 32 horizontally, 16 vertically |
| `chunk` | All block geometry in the requested box, including behind walls | 32 horizontally, full dimension height |

All reach values are axis-aligned radii measured from the body's block position.
Chunk mode reads only full chunks already available on the server. It does not
load/generate remote chunks or grant whole-world access. This initial mode does
not reproduce a client's chunk subscription: `client_equivalent` is false.

Entity sensing is independent. All presets default to occluded entities within
the existing 8-horizontal/4-vertical bounding-box expansion. Larger entity range
and `unoccluded` entity access must be explicitly selected. Terrain access does
not change block interaction reach, movement physics, or control expiry.

## Configure and inspect

Commands run from the repository in PowerShell:

```powershell
uv run --locked mclab awareness show --preset legacy
uv run --locked mclab awareness show --preset visible --horizontal-radius-blocks 24 --vertical-radius-blocks 12 --output runtime/visible-24.json
uv run --locked mclab awareness show --preset chunk --output runtime/chunk-32.json
uv run --locked mclab awareness status
uv run --locked mclab awareness check
```

`show` resolves and validates configuration without changing the server. An
exported file contains the complete versioned configuration. `status` reads the
server's current configuration, episode revision, and acquisition progress.
`check` spawns a development body, runs native sensor fixtures, restores the
fixture, despawns, and saves evidence in `results/awareness/`. It requires the
current mod to be built/installed and the lab server running. It is not scored
qualification or a navigation benchmark.

| Flag | Accepted values |
| --- | --- |
| `--horizontal-radius-blocks` | 1-64 |
| `--vertical-radius-blocks` | 1-64; `-1` means full height in chunk mode only |
| `--entity-radius-blocks` | 1-64 |
| `--entity-vertical-radius-blocks` | 1-64 |
| `--entity-visibility` | `visible` or `unoccluded` |
| `--update-interval-ticks` | 1-20; default 5 |
| `--extra-scan-cells-per-update` | 1-8192; default 2048 |
| `--extra-scan-budget-ms` | 1-10; default 3 |

The legacy preset rejects any changed setting. Choose visible/chunk to adjust
knobs.

`visible` entities pass a ray from the eye (block outlines and fluids occlude). The
legacy preset aims it at the box centre only (frozen). The development presets
(`visible`, `chunk`, `sections`) also aim just under the box's top, and an entity is seen
when either ray is clear, as a player sees any part of it. A drop sunk in a one-layer
snow cover or in grass has its centre at the cover's surface; the centre ray alone hid
a porkchop 3 blocks from the companion for 4 s (combat trial 20261123T203045Z). The server independently validates schema, types, and ranges; malformed
or unknown fields are rejected before admitting a run.

Changing profiles requires a new episode. Configuration cannot
be hot-swapped during a run. Sensor buffers, scheduled actions, and replay map
memory are cleared across awareness revisions. Frozen qualification spawn/course interfaces
reject awareness overrides. Switching back to legacy uses the original profile
and does not inherit geometry acquired by the broader run.

## Acquisition and remaining work

The new modes refresh the immediate neighborhood (up to 8 horizontal / 4 vertical
blocks) on each update. Larger regions are scanned outward from the body in
nearest-first shells, incrementally with cell and
time limits on the extra work. These are additional-work limits, not a maximum
for the entire sensor tick. Each publication contains the local refresh plus a
batch of additional observed cells; it is not a full replacement map. Air cells
are explicit. Missing cells remain unknown.

Coverage reports include cursor/volume, completed sweeps, unavailable cells,
returned cells, sample tick/time, and anchor. A completed sweep does not guarantee
full current knowledge: chunks can be unavailable, visibility can hide cells,
and the body/world can move during acquisition. `full_coverage_claimed` therefore
remains false. Large full-height requests can take many updates; status exposes
that cost instead of presenting the radius as immediately known.

The Java navigator does not use this sensor: it reads the live world.

## `sections` preset (retired transport, Dec 19, 2026)

The Oct 30 whole-section scanner (`terrain_encoding=sections-v1`, a
`terrain_sections` batch in `/policy`, a delivered-when-served rule and carried
unread batches) fed the Python world memory. That memory is deleted (tracking
issue #75), and with it `ServedTerrain`, `TerrainBatch` and `SectionScheduler`
in the mod. `/policy` is a plain read again: it returns the latest snapshot and
consumes nothing, so a client that reads it and discards the result loses
nothing.

The preset name `sections` stays valid because run configs, the dashboard and
`config/stepc/awareness-sections-64*.json` use it. It now samples like
`chunk`: near refresh, the vertical spine and the incremental sweep, with
`visible_blocks` cells and the preset's cell budget. Dropping or renaming the
preset was the follow-up: D2 (Dec 19, 2026) dropped the preset field altogether.
The Oct 31 delivery notes and the `-fast` profile findings are in
`STEP_C_PROGRESS_2026-10-29.md`.
