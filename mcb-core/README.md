# mcb-core

Plain Java 25 library holding the bots' decision logic. No Minecraft, Fabric or Carpet types:
the build refuses any `net.minecraft`, `net.fabricmc`, `com.mojang` or Carpet dependency.
mcb-body (the Fabric mod) consumes it as a composite build (`includeBuild('../mcb-core')`)
and copies the classes of every unit except sim into its own jar (it finds them by directory), so the
server still loads one mod jar. Architecture and rules: `docs/ARCHITECTURE_CONTRACTS.md`.

## Subprojects

| Project    | Packages                                  | Depends on            |
|------------|-------------------------------------------|-----------------------|
| `base`     | `com.vulpine.mcb.core.{world,body,job,item}` | Gson (server's copy) |
| `route`    | `com.vulpine.mcb.body` (moved from mcb-body; `WindLift` table too) | base, Gson (server's copy) |
| `reach`    | `com.vulpine.mcb.core.reach`              | base, route (`RouteGeometry`) |
| `nav`      | `com.vulpine.mcb.core.nav`                | base, route, reach    |
| `supply`   | `com.vulpine.mcb.core.supply`             | base, reach           |
| `trees`    | `com.vulpine.mcb.core.trees`              | base                  |
| `building` | `com.vulpine.mcb.core.build`              | base, reach, supply, trees |
| `sim`      | `com.vulpine.mcb.core.sim`                | base, reach           |
| `gather`   | `com.vulpine.mcb.core.gather`             | base, reach, supply, trees |
| `combat`   | `com.vulpine.mcb.core.combat`             | base, reach, route (`FallDamage`, `WindLift`) |
| `companion`| `com.vulpine.mcb.core.companion`          | base, combat, reach   |
| `arena`    | `com.vulpine.mcb.core.arena`              | base, Gson (server's copy) |

`reach` is the one implementation of standing spots, reach and placement line of sight.
Every project except `base` and `sim` also has `sim` on its test classpath.

State (Nov 30, 2026; test counts from the work session, rerun `check` for current numbers):
`base` 194 tests; `route` 37; `reach` 191; `nav` 222; `supply` 334; `sim` 254; `building` 211 and matches the Python
goldens for build order and rules (given_up, house-large, small-house, floating-bridge) and has
`BuildJob`, but materials do not yet go through the supply ledger and it is not a job kind in the
mod. `sim` defaults to the stand-in `BasicRules`; it can run on the real `ReachRules`, and its
walker is its own (no drops). Golden data is under `golden/` and its generators under
`golden/generators/` (they import the Python modules that will later be deleted). Plans for
the units not yet ported are in `docs/migration/`.

Dependency rule: only the edges above. A unit never depends on a sibling it is not listed
with; shared mechanisms go down into `base`. The build unit's project is `building` because
a directory named `build` collides with build outputs (`.gitignore`, Gradle, the `build` task).

Every project's tests may use `testFixtures(project(':base'))` (already wired):
`MemoryWorld` (in-memory `WorldView` that reports `WorldChanges`), `ScriptedBody`
(records actions, the test settles them) and `Golden` (reads `mcb-core/golden/`, .gz
included; the folder reaches tests as system property `mcb.golden`).

## Running

From the repo root in PowerShell, with the repo JDK and Gradle cache:

```powershell
$env:JAVA_HOME = (Get-ChildItem runtime/toolchains/jdk -Directory | Select-Object -First 1).FullName
$env:GRADLE_USER_HOME = "$PWD/runtime/gradle-cache"
mcb-core/gradlew.bat -p mcb-core :nav:check      # one unit: tests + coverage gate
mcb-core/gradlew.bat -p mcb-core :nav:test --tests '*NavigatorTest'
mcb-core/gradlew.bat -p mcb-core check           # every unit
```

`check` runs JUnit 5 and then JaCoCo's gate: at least 80% line coverage per package
(`route` is exempt until its main()-style tests in mcb-body move here). Reports:
`mcb-core/<project>/build/reports/tests/test/index.html` and
`mcb-core/<project>/build/reports/jacoco/test/html/index.html` (XML beside it).

`scripts/build-mod.ps1` builds and checks mcb-core before the mods. Dependencies are locked
(`<project>/gradle.lockfile`, `gradle/verification-metadata.xml`): after changing a
dependency run `scripts/build-mod.ps1 -UpdateLocks`. Tests run in one JVM per project with
UTC, en-US, UTF-8 and method-name order, so results do not depend on the machine.
