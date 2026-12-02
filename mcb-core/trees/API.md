# trees API (`com.vulpine.mcb.core.trees`)

What a tree is, and one body taking one down. Depends on base. Used by building (clearing a site) and gather (logs).

## What is a tree (`Trees`, `Tree`)
`kept` is a `Predicate<Cell>`: cells that are no part of any tree (a house's logs, protected cells). A trunk ends at one.

| Member | Meaning |
|---|---|
| `Trees.treeAt(world, log, kept)` | The tree the log belongs to, with or without a canopy; null for a kept log or one standing on a kept log |
| `Trees.find(world, search, margin, kept, leafless)`, `inTheWay(world, footprint, kept, leafless)` | Trees whose logs or canopy meet the cells; canopy-less stands only if `leafless` |
| `Trees.grown(world, tree)` | Some leaf was not put down by a player (`persistent=false`). Without one it may be a build |
| `Trees.isHuge(tree)` | A 2x2 trunk or more than `HUGE_LOGS` (40) logs |
| `Trees.isLog / isLeaf / isSoft(state)`, `fellingOrder(trees, from)` | Block classes; trees nearest first |
| `Tree(base, trunk, branches, leaves)` | `allLogs()`, `logsBottomUp(world)` (still standing), `claim()` |
| `Tree.claim()` | `ClaimKey.tree(base)`: one body to a tree, whatever its job |

A half-felled tree has a new base. Build keeps the tree it found; gather also claims every log as `cell`.

## Felling (`Fell`, a base `Task`)
```java
Fell fell = new Fell(body, world, tree, rules, sight); // or (.., rules, tool, sight) with Function<Cell, String> tool; nothing is sent yet
switch (fell.tick(tick)) { ... }                       // once per tick until DONE / FAILED
```
| Member | Meaning |
|---|---|
| `tick` / `reason` / `cancel` | as any `Task`. DONE = no log of the tree stands (whoever broke it). FAILED = every log left was tried from here and from where the navigator could get to; `reason()` is the last refusal (`unreachable`, `no_line_of_sight`, `entity_in_way`, `cancelled`...). A later attempt is a new `Fell` |
| `left()` | logs still standing that may be broken, lowest first |
| `op()`, `target()`, `action()` | the action running, named as `StallWatch.check` wants it (`goTo` / `breakBlock`) |
| `ended()` | the op that ended in the last tick, or null |

`BreakSight.breaks(pose, cell)` is the body's own verdict on a break (reach's `ReachCheck.breakFrom` from the
real eye, which the body applies too). Trees does not depend on reach, so the host builds it: gather from
`new ReachCheck(job.reach()).breakFrom(ReachCheck.eye(pose), cell).ok()`, building from its `WorkReach.check`.

Beside the trunk it breaks every log the sight says yes to, bottom-up, steps into the column the trunk stood in,
breaks upward, then walks to each log still out of reach (the navigator climbs). A log is never sent to the body to
find out whether it is seen. For a log the sight denies and the arm could reach, the soft block (leaf, vine, plant)
nearest the eye that is first on a line from the eye to some point of the log is cut, when the sight says the body
can break it. A pillar standing in the trunk's cells is broken from under the feet on the way down.
Cells in `rules.protectedCells()` are never broken and do not count as left. The tool is what `tool` names for a
cell, the body's best where it names none. Claims and drops are the caller's.
