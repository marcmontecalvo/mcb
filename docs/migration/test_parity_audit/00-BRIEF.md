# Python → Java test-parity audit: shared brief

READ-ONLY AUDIT. Do not edit, create or delete anything in the repo. Do not implement, fix or write tests. Do not run
Gradle, pytest, servers or any live run. Never kill processes. The only file you write is your report (path below).

Repo (git worktree, run everything from here): the repo root

## Why

The MCB bot logic is being moved from Python (`src/mclab/`) to Java (`mcb-core/<unit>/`, the mod in `mcb-body/`).
Each feature was ported, but the Python tests were not all carried across. Behaviors that lived inside recovery
steps were lost. Two found live so far:
- Python gather (commit `22c8f7f8`, test in `tests/test_gather_runner.py`): a chest that will not open has the block
  on its lid cleared, the bot retries from a fresh spot. Java `mcb-core/supply/.../ContainerRun.java` gives the
  chest up as unreachable after one failed open; no Java test for the retry.
- Java commit `fee4ad14` (Dec 2): a walk to a tree may not break that tree's logs, so an odd tree whose only stand
  is through a log now fails to fell. Python just cut through.

Your job: for every Python test in your piece, decide whether a Java test covers the same behavior, and if not,
whether the Java code even has the behavior.

## Where things are

- Python tests: `tests/`. Removed tests: read the old file with `git show <commit>^:tests/<file>` where `<commit>`
  is the commit that removed it (given in your input list). Also read the Python code under test when the test
  alone doesn't make the behavior clear (`git show <commit>^:src/mclab/<module>.py` for deleted code).
- Java code: `mcb-core/{base,nav,route,reach,trees,supply,gather,building,companion,sim}/src/main`, and the mod
  `mcb-body/src/main`. Java tests: `mcb-core/*/src/test`, `mcb-body/src/verification`, `mcb-lab/src/verification`,
  goldens under `mcb-core/golden/` (golden generators replay Python cases; a golden case counts as coverage only
  if its data actually contains the case).
- Each unit has `mcb-core/<unit>/API.md`. Port specs: `docs/migration/*_port_spec.md`, `py_nav_delete_plan.md`,
  `py_inventory.md`. Decisions that dropped behavior on purpose: `docs/DECISIONS.md`, `docs/DECISION_MATRIX.md`,
  `docs/NAVIGATION_DIRECTION_2026-10-28.md` (overrides older docs). Commit messages often say why a test went.
- Code search: CodeGraph is indexed. Shell: `codegraph explore "<symbols or question>"` (run from the repo root).
  Grep/Glob work too. Search Java tests by behavior words, not only by names: Java tests are named differently.

## What is live where (verify for your piece if it matters)

- Navigation: the Python engine was deleted (Nov 13 `11ce5bf0`, Nov 30 `2145cf6f` S4 lab flows, `18450385` S6).
  Live navigation is the Java navigator (`nav`, `route`, `reach`) plus the mod's motors (`mcb-body`).
- Companion goto and follow: Java jobs (`mcb-core/companion`) since Dec 1 `fb1f55fd`; Python follow deleted.
- Gather: `scripts/run-gather.py` drives the Java gather job (`gather`, `trees`, `supply`) since Dec 2 `812b53ac`.
  The Python gather modules still exist for the Python build path (`companion_jobs.build_job`, `run-build.py`).
  Check whether the companion's own gather command is Java or Python today (`src/mclab/companion_session.py`).
- Build: the Java build unit (`mcb-core/building`) exists and runs in the simulator but has never passed live;
  live builds still run the Python `build_runner`. For build behavior, audit against the Java build unit anyway:
  it is the replacement, and every gap must be known before the switch.
- Not ported at all (no Java unit yet): combat, defense, consumables, LLM/chat, arena, dashboard, lab tooling.

## Status vocabulary (exactly one per Python test)

- `COVERED`: a Java test asserts the same behavior. Cite `path:line` and `Class#method`.
- `PARTIAL`: a Java test covers part of it. Say exactly which case is not asserted.
- `MISSING-TEST`: the Java code does the behavior (cite `path:line` of the code) but no Java test asserts it.
- `MISSING-BEHAVIOR`: Java has neither the behavior nor a test. The Python behavior was lost. Cite where it should
  live (class/method) and what Java does instead in that situation.
- `OBSOLETE`: the behavior was dropped or replaced on purpose by a different design. Cite the decision, doc line
  or commit that says so. "Java does it differently" without a cited reason is not OBSOLETE: it is a gap.
- `STILL-PYTHON`: the behavior has no Java unit yet (see "Not ported") and the live path is still Python. Name the
  future unit.
- `PLUMBING`: Python-only mechanics with no Java counterpart needed (HTTP/bridge transport, JSON shape, CLI flags,
  file IO, process management, fakes for the Python runner). Say in five words what it is.

Be strict. COVERED needs a Java assertion of the same outcome in the same situation, not just a test of the same
class. When unsure between COVERED and PARTIAL, pick PARTIAL and say what is unproven. For every MISSING-BEHAVIOR,
open the Java code and confirm the behavior really is absent (grep its event names, reasons, method names).

Priority for PARTIAL / MISSING-TEST / MISSING-BEHAVIOR:
- `P1`: a recovery or failure path whose absence can end, stall or strand a live run (give-ups, retries, unstick,
  refusals, "unreachable", wrong stop reason).
- `P2`: a wrong result or wasted work, but the run finishes.
- `P3`: reporting, events, wording.

## Report (write it to `<scratchpad>/audit/<piece>.md`, path given in your prompt)

```
# <piece>: <one-line scope>

Python files: ... | Java searched: ... | Tests audited: N
Counts: COVERED a, PARTIAL b, MISSING-TEST c, MISSING-BEHAVIOR d, OBSOLETE e, STILL-PYTHON f, PLUMBING g

## Gaps (PARTIAL, MISSING-TEST, MISSING-BEHAVIOR), P1 first
### <P1> <short title>
- Python: `tests/test_x.py::test_name` (current | removed in <commit>) — what it proved, one or two sentences
- Java today: what the Java code does in this situation, with `path:line`
- Status: MISSING-BEHAVIOR | MISSING-TEST | PARTIAL (+ what is not asserted)
- Proposed Java test: `<Unit>/<TestClass>#<methodName>` — the situation and the expected outcome in one or two
  sentences (describe it; no code)

## Full table
| Python test | Origin | Behavior (one sentence) | Status | Java evidence | Note | Pri |
|---|---|---|---|---|---|---|
```

Origin is `current` or `removed <commit>`. Every Python test in your input appears exactly once in the full table,
in input order. Group closely related gaps under one heading when they are one missing behavior, but list every
Python test in the table.

When done, reply with at most 150 words: the counts line, and your P1 gaps as one line each. The report file is the
deliverable; the reply is just a pointer.
