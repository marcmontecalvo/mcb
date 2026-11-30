# Spatial memory

The world memory of a companion session: a durable SQLite map and a bounded active map
(`src/mclab/spatial_memory.py`). The Python planner and motor it once fed are deleted;
walks are the Java navigator's, which reads the live world and not this map. The gather,
build and site planners still read it.

## Storage and recall contract

`MapIdentity` requires an explicit world/save identity, reset generation,
dimension and exact awareness configuration. Seed equality is insufficient.
Callers must allocate a new generation after restoring/resetting a save and a
unique observation session after restarting a controller process. Partitions
cannot recall one another's facts, including broad-to-restricted profiles.

`SpatialMemory.ingest()` accepts admitted geometry, owns its nested data, updates
a bounded LRU working map and queues writes without disk access. The defaults
are 20,000 active cells and 16 pending batches, with an additional 128 MiB
accounted cell-data budget and 128 MiB persistence-data budget. The worker coalesces repeated
cell updates and commits whole batches in WAL transactions. Explicit air replaces
old blocks; absent cells remain unknown. Each cell retains acquisition tick,
wall-clock timestamp and observation session. Entities are not persisted.

`flush()`/`close()` establish durability with a deadline. An unflushed queue is
not durable. Queue overflow or writer failure rejects further policy access;
flushing/closing marks that namespace untrusted. Recovery requires a new map
generation and rescan. A crash cannot partially commit a SQLite batch; uncommitted
observations are lost. The archive makes no complete-coverage claim.

`recall(center, radius, height)` is an explicit bounded disk operation. It restores nearby admitted historical facts into active
memory, without making them fresh. `snapshot()` supplies an independent planning
view. `fresh(tick)` only returns cells from the current observation session and
the permitted age window. Durable history alone cannot authorize movement.

The archive now stores sparse 16-cube palette sections compressed with zlib.
Per-cell observation provenance survives compression. Existing schema-one cell
archives migrate transactionally to schema two, across all namespaces; coverage
gaps survive migration. Partial updates merge within a transaction, including
explicit air, without deleting untouched neighbors. Independent writers serialize
the read/merge/write transaction. Failed migration preserves the old cell table.
Recall decodes one section at a time and retains only the requested nearest cells.
Compression runs on the persistence worker.
Section updates now merge palette indices and provenance rows directly. They
avoid expanding and deep-copying unchanged geometry before recompression; unused
palette states are removed each write. The schema-two disk format, transactional
merge, explicit air/unknown behavior and independent public decode remain the same.

Companion sessions use `sections-v1` transport: a sparse set
of section-local cell indices, a geometry palette and per-cell observation ticks.
The server captures immutable facts on its tick thread; palette construction is
lazy and cached on the HTTP serialization thread. Historical event batches retain
compact rows after serialization instead of expanded cell maps. The Python driver
validates bounds, sample epoch, duplicates, collision facts and declared cell count
before exposing expanded facts. Missing cells remain unknown.
Malformed or incomplete samples stop admission rather than fabricating coverage.
Legacy observations retain the cell-list format. These compact samples still
represent incremental observations, not complete sections or transport deltas.
Cell data is charged using Python object sizes, including nested facts and an
index-entry allowance. Repeated native geometry uses cached charges; positions
and observation provenance are charged separately. Shared facts are charged more
than once, so this is conservative cell-data accounting, not a process-RSS limit.
The persistence charge includes batches already taken by the writer, until their
transaction finishes. Byte overflow fails closed just like queue overflow.
SQLite pages and allocator arenas require separate process
measurements. Recall latency and database size still need larger-world evidence.

The memory policy (run config `planner.memory`, `MemoryPolicy`) has these exact fields:

```json
{
  "memory_mode": "persistent",
  "use_historical_geometry": true,
  "active_map_budget_mb": 128,
  "persistence_queue_budget_mb": 128
}
```

`current` keeps policy-visible geometry within the fresh five-tick window and
current configured reach. `session` retains this session's admitted geometry
in the bounded hot map. Both modes skip durable observation writes and reject
archive recall. `persistent` writes admitted facts and permits explicit historical
recall. Turning `use_historical_geometry` off restricts both planning views to
fresh, in-range facts and rejects historical recall, including after displacement.
Mode/access changes require a fresh memory instance.
