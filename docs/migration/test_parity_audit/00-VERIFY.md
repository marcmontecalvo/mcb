# Verification pass: shared brief

You are checking another agent's test-parity audit report. Read `BRIEF.md` in this folder first: it defines the
audit, the status vocabulary and the priorities. The reports were written fast and some rows were matched from Java
test NAMES without reading the assertions. Your job is to make each report you are given trustworthy. Be adversarial:
assume a claim is wrong until the code shows it.

READ-ONLY on the repo (the repo root): do not edit, build, run tests,
start servers or kill processes. You DO edit the report file(s) you are given, in place, in this scratchpad folder.

For each report:

1. **Every gap under "## Gaps"** (PARTIAL, MISSING-TEST, MISSING-BEHAVIOR): open the cited Java code and tests and
   confirm the claim. Grep the Java for the behavior by words, events, reasons and method names, not just the cited
   class. If Java does have the behavior and a test, downgrade the status and say which test. If the gap is real,
   keep it and fix any wrong `path:line`. Re-judge the priority against BRIEF.md (P1 = can end, stall or strand a live
   run). Mark each gap heading's first bullet line with `Verified: confirmed | changed (<what>) | refuted (<why>)`.
2. **Every COVERED row**: open the cited Java test and confirm it asserts the same outcome in the same situation. If a
   report has more than 25 COVERED rows, check 25 picked across the whole table (not the first 25) and say which.
   Wrong ones become PARTIAL or a gap (add a gap section if it becomes a gap).
3. **Every OBSOLETE row**: it needs a citation (decision doc line, delete-plan stage, commit) that says the behavior
   was dropped or replaced on purpose. "The Python engine was deleted" alone is not enough: a deleted engine's
   behavior that the Java navigator should still have (e.g. exploring for an unknown goal, remembering failures,
   look-ahead) is a gap. Check whether Java does it; reclassify if not justified.
4. **STILL-PYTHON rows** for behavior the Java unit that replaces the Python path will need when it goes live (for
   example a Java build or gather job that lacks something the Python runner does) are gaps, not STILL-PYTHON.
   STILL-PYTHON is only for areas with no Java unit at all (combat, consumables, LLM, arena, dashboard). Where a
   behavior is shared (e.g. eating during a build), reclassify as MISSING-BEHAVIOR with the future unit noted.
5. **Names**: every Python test in the full table must be written exactly as `tests/test_<file>.py::test_<name>`
   (full function name, as in the source or the removed commit). Fix abbreviated or prefix-less names.
6. Recount the Counts line from the table after your changes.

Append at the end of each report:

```
## Verification
Checked by: second pass. Gaps checked: n (confirmed a, changed b, refuted c). COVERED rows checked: n (wrong: m).
OBSOLETE rows checked: n (reclassified: m). STILL-PYTHON reclassified: m. Names fixed: m.
Changes: one line per change: <test> <old status/pri> -> <new status/pri>: <reason>
```

Reply in at most 120 words: per report, the verification line, and any new or refuted P1.
