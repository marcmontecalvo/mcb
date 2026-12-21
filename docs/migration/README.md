# Java migration specs

Working specs for moving the bots' decision logic from Python into plain Java (`mcb-core/`) and the
mod. They were written during the Nov 29-30, 2026 migration work and copied here so they survive.
Current state and next steps: [ROADMAP.md](../ROADMAP.md) "Java migration: state and next steps".
Decisions: [DECISIONS.md](../DECISIONS.md) "Java migration, first wave".

**`ARCHITECTURE.md` is the binding spec for the migration** (units, dependency rules, contracts).
Where another file here disagrees with it, `ARCHITECTURE.md` wins.

The specs for units that are not yet ported (combat and world) are plans, not descriptions of code.
The units that exist are the folders of `mcb-core/`, each with its `API.md` (building, gather and
companion are partial: see IMPLEMENTED.md and the handoffs). Do not read a spec as proof that its unit works.

| File | What it is |
|---|---|
| `ARCHITECTURE.md` | Binding spec: units, dependencies, ports, test rules |
| `nav_port_spec.md` | Plan for the navigator port (now built in `mcb-core/nav`; the spec is the design record) |
| `PLAN_2026-12-19.md` | **Start here.** What is left to port after part 1 (chunks A–C): chunk D, the arena slices, the chat track, then combat; and what stays in Python |
| `ARENA_PORT_2026-12-20.md` | Design for the six arena slices: the `mcb-core/arena` unit, the wire ops, what each slice deletes and its live check |
| `HANDOFF_2026-12-08.md` | Final handoff of the Dec 6–8 thread: slice 3 (since merged) and the lessons learned |
| `HANDOFF_2026-12-07.md` | Status after December 7: slices on main, #75 slice 3 in flight (status parts replaced by Dec 8) |
| `HANDOFF_2026-12-14_RUN_20261212T161806.md` | The investigation of the December 12 house-large death; its nine faults were fixed December 15 |
| `HANDOFF_2026-12-03.md` | Status after December 3, piece by piece (replaced by Dec 7) |
| `HANDOFF_2026-12-02.md` | Status after December 2: what was owed live, waiting on the owner, and next (status parts replaced by Dec 7) |
| `HANDOFF_2026-12-01.md` | Back burner, open questions, the December 2 findings pass, working rules and traps (replaces `HANDOFF_2026-11-30.md`) |
| `gather_port_spec.md` | Plan for the gather unit (first part in progress on `t3/gather-java-unit`) |
| `companion_port_spec.md` | Plan for companion jobs (goto, follow, gather, build) in Java. goto and follow are done offline; gather and build wait for live qualification: `handoff_companion.md` |
| `combat_world_port_spec.md` | Plan for combat deciders and named places in Java (not started) |
| `py_nav_delete_plan.md` | Staged plan for deleting the Python navigation code; S1-S6 are done, S7 (dead Java ops) remains |
| `py_inventory.md` | Inventory of the Python modules and what each unit takes over |
| `TEST_PARITY_AUDIT_2026-12-03.md` | Every Python test (current and removed) checked against the Java that replaces it: 13 P1 gaps, decisions needed, proposed Java tests. Per-piece tables in `test_parity_audit/` |
| `java_inventory.md` | Inventory of the Java the mod already had |
| `build_flow.md` | Map of how the Python build runs, step by step |
| `part_runner.md`, `part_site_materials.md`, `part_body.md` | Partial reports behind the build flow map: structure and details runner, site prep and materials, body ops and tick loop. Some lines are marked "inferred" |
| `build_design.md` | Design spec for the Java build unit (binding together with `ARCHITECTURE.md`) |
| `sim_calibration.md`, `sim_calibration.json` | One-bot build time calibration for the N-bot simulator, and its data |

The golden-data generators are in `mcb-core/golden/generators/`; see `mcb-core/golden/README.md`.
