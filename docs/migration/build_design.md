# BUILD unit design (lead's spec for its subagents; binding with arch.md)

Subproject `D:\mcb-wt\multi-build\mcb-core\building`, package root `com.vulpine.mcb.core.build`.
Gradle (PowerShell, repo root D:\mcb-wt\multi-build):
```
$env:JAVA_HOME = (Get-ChildItem runtime/toolchains/jdk -Directory | Select-Object -First 1).FullName
$env:GRADLE_USER_HOME = "$PWD/runtime/gradle-cache"
mcb-core/gradlew.bat -p mcb-core :building:check --console=plain -q      # tests + 80% line gate per package
mcb-core/gradlew.bat -p mcb-core :building:test --tests '*GateTest' --console=plain -q
```
Coverage XML: `mcb-core/building/build/reports/jacoco/test/jacocoTestReport.xml`.
**Always run Gradle through the mutex wrapper** (several BUILD agents share `building/build/`; it serializes them):
`pwsh -File C:\Users\marcm\AppData\Local\Temp\claude\9980b3e1c043b142\55ac3186-086f-4b15-8703-e3a14d0a8c7d\scratchpad\gb.ps1 :building:test --tests '*GateTest'`
(any Gradle args; sets JAVA_HOME / GRADLE_USER_HOME itself). If the build fails in a package you do not own, it is
another agent mid-edit: wait a minute and retry; never edit their files.

Done so far: `build.rules` (see its sources; all goldens match): BlockFacts (`vanilla()`), States (`parse` cache,
`isSolid`, `sturdyUp`, `isScaffolding`, `SCAFFOLDING`, `classify`, `same`, `placeState`, ...), Materials (`cost`,
`itemForState`, `stateMaterials`, `heldTool`), Transform, ClickFace, Template, Diff/Verdict, Gate/GateReason, Zones/Zone,
GivenUp. Test helpers: `build.testing.GoldenWorlds`, `build.testing.Facts` (`Facts.smallPack()` = tests/test_build_plan.py BLOCKS).
The sim unit also publishes `com.vulpine.mcb.core.sim.GoldenWorlds` (same world forms); new tests may use either.

## Packages (each piece owns its files; never edit another piece's files, ask the lead)

| package | holds | Python source |
|---|---|---|
| `build.rules` | BlockFacts, States (classification), Materials, Transform, ClickFace, Template, Diff/Verdict, Gate, Zones, GivenUp | build_plan.py 1-480, 543-591, 923-1130; schematic.py; place_state.py |
| `build.scaffold` | scaffolding game rules, column/tower/bridge cells, props, sealed air, exits/traps, cleanup | scaffolding.py; build_plan.py 483-900, 995-1040, 1569-1594 |
| `build.site` | site area, plan, fill stock/item, hill dirt, rings/workable, tree finding | site_prep.py, tree_removal.py |
| `build.order` | PlaceRules (readiness of every template cell), task pool | build_plan.next_actions 1131-1566 |
| `build` | BuildBoard, BuildTask, Worker, BuildJob, options, snapshot | build_runner.py, companion_jobs.py (shape only) |

Test sources mirror the packages under `src/test/java`. Shared test helpers for golden parsing live in
`src/test/java/com/vulpine/mcb/core/build/testing/` (package `com.vulpine.mcb.core.build.testing`): `GoldenWorlds`
(world forms from golden/README.md -> `WorldView`), `Facts` (loads block facts once). Use them; add to them only if you own them.

## Conventions
- States are canonical strings (`BlockState.canonical`), compared as strings. Parse through an interning cache
  (`States.parse(String)` returning `BlockState`, memoized in a HashMap) because rule passes run every tick.
- World access only through `WorldView.state(Cell)`; null = not loaded (never assumed air or support).
- Python `dict` insertion order matters where the golden README says so: use LinkedHashMap.
- No per-bot memory, no skip counters, no retry limits. Where Python takes a `skipped` set, Java takes a
  `Set<Cell> deferred` (cells temporarily set aside by a worker's backoff; it expires), same semantics in the rule.
- Not ported (say so in a class comment or your report): the `storeys` order (A/B variant; default is zones),
  `fetch_first`/`limit`/`near`/`focus` batch shaping (single-bot shape), stance search (REACH unit), walking
  (`Body.goTo`), materials trip planning (SUPPLY unit).
- Comments explain why (keep the live-run references from Python where they justify a rule). Classes under ~400 lines.
- TDD: write the golden test first, watch it fail, implement.
- Do not touch anything outside `mcb-core/building` (except reading). No git commits/stash/reset/checkout/clean.
  Python files are read-only references.
