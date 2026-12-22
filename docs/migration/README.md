# Java migration records

The bots' decision logic moved from Python into plain Java (`mcb-core/`) and the mod. How the code is
arranged now: [ARCHITECTURE.md](../ARCHITECTURE.md) and each unit's `mcb-core/<unit>/API.md`. This folder
holds what is still in use:

| File | What it is |
|---|---|
| [PLAN_2026-12-19.md](PLAN_2026-12-19.md) | **Start here.** What is left to port, in order, and what stays in Python |
| [ARENA_PORT_2026-12-20.md](ARENA_PORT_2026-12-20.md) | The six arena slices: the `mcb-core/arena` unit, the wire ops, what each slice deletes and its live check |
| [FIX_PARITY_MATRIX_2026-12-07.md](FIX_PARITY_MATRIX_2026-12-07.md) | Every Java fault compared with how the old Python handled it; a new fix adds a row |

The generators of the golden test data are in `mcb-core/golden/generators/`; see
[mcb-core/golden/README.md](../../mcb-core/golden/README.md).

The port specs, inventories, handoffs and the Python-to-Java test audit were removed once their work was
done. Read one with `git show 33cf79c6:docs/migration/<name>`.
