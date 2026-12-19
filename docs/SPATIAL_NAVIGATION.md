# Spatial memory (removed Dec 19, 2026)

The Python world memory of a companion session (a durable SQLite map plus a bounded
active map: `spatial_memory`, `spatial_archive`, `section_codec`, `pathing_grid`,
`grid_cache`, `collision_geometry`, `memory_policy`, `terrain_transport`,
`observation_worker`, `interaction_goal`) is deleted (tracking issue #75, slice 4).
Nothing in the Python client keeps a map of the world any more.

- Walks are the Java navigator's, which reads the live world.
- Gather, build and site planning run in Java on the live world.
- `/policy` carries `visible_blocks` cells only; the `sections-v1` transport and its
  served-batch bookkeeping are gone from the mod as well (see
  [AWARENESS_MODES.md](AWARENESS_MODES.md), [BRIDGE_PROTOCOL.md](BRIDGE_PROTOCOL.md)).
- Run configs no longer carry `planner.memory` (`MemoryPolicy`); run config schema 3
  has no `planner` section (schema 4 adds back only the viewing switch `run.show_markers`).
- Scripts that need to know what a cell holds read it from the world:
  `mclab.jobs_client.world_states(bridge, box)`.

The storage, recall and memory-policy contract that used to live here is recoverable
from git history (any commit before the removal).
