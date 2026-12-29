import { describe, expect, it } from "vitest";
import {
  type Build,
  type BuildStats,
  buildChange,
  compareBuilds,
  compareRuns,
  type Comparison,
  logNote,
  measured,
  moved,
  type Run,
  type Section,
  span,
  verdict,
} from "./compare";

const attempt = (key: string, status = "Success", ticks: number | null = 200) => ({
  key,
  label: key,
  status,
  reason: MISSING,
  ticks,
  damage: 0,
});
const MISSING = "Not recorded";
const metric = (value: number | null, samples = 2, out_of = 2) => ({ value, samples, out_of });
const run = (more: Partial<Comparison> = {}, row: Partial<Run> = {}): Run => ({
  stage: "gather",
  status: "passed",
  ...row,
  comparison: {
    metrics: { success_ticks: metric(200), damage: metric(0) },
    attempts: [attempt("Seed 1"), attempt("Seed 2")],
    counts: { success: 2 },
    expected: 2,
    failure_reasons: [],
    tasks_known: true,
    task_key: "same",
    settings: {},
    ...more,
  },
});
const texts = (sections: Section[], label: string) =>
  sections
    .flatMap((s) => s.rows)
    .find((r) => r.label === label)
    ?.cells.map((c) => c.text);
const tones = (sections: Section[], label: string) =>
  sections
    .flatMap((s) => s.rows)
    .find((r) => r.label === label)
    ?.cells.map((c) => c.tone || "");
const TIME = "Median time of the successes";

describe("measured", () => {
  it("shows ticks as game seconds and never a zero for what is missing", () => {
    expect(measured(250, "game s")).toBe("12.5 game s");
    expect(measured(0, "HP")).toBe("0 HP");
    for (const missing of [null, undefined, NaN, -1]) expect(measured(missing, "HP")).toBe(MISSING);
  });
});

describe("compareRuns", () => {
  const slow = run({ metrics: { success_ticks: metric(300), damage: metric(0) } });
  it("marks the faster run when both did the same and everything succeeded", () => {
    const { sameTasks, main } = compareRuns([run(), slow]);
    expect(sameTasks).toBe(true);
    expect(texts(main, TIME)).toEqual(["10 game s", "15 game s"]);
    expect(tones(main, TIME)).toEqual(["better", ""]);
    expect(tones(main, "Health lost, total")).toEqual(["", ""]); // equal: nobody wins
  });
  it("marks nothing when the tasks differ, an attempt failed or a sample is missing", () => {
    const metrics = { success_ticks: metric(300) };
    const failed = [attempt("Seed 1"), attempt("Seed 2", "Failed")];
    for (const other of [
      run({ metrics, task_key: "other" }),
      run({ metrics, tasks_known: false }),
      run({ metrics, attempts: failed, counts: { success: 1, failed: 1 } }),
      run({ metrics: { success_ticks: metric(300, 1, 2) } }),
      run({ metrics, expected: 5 }),
    ])
      expect(tones(compareRuns([run(), other]).main, TIME)).toEqual(["", ""]);
  });
  it("counts planned attempts that never ran against the success rate", () => {
    const { main } = compareRuns([run(), run({ expected: 4 })]);
    expect(texts(main, "Success rate")).toEqual(["100.0%", "50.0%"]);
  });
  it("leaves out measures no run has and says how many attempts were measured", () => {
    const { main } = compareRuns([run(), run({ metrics: { damage: metric(3, 1, 2) } })]);
    expect(texts(main, "Blocks broken")).toBeUndefined();
    expect(texts(main, TIME)).toEqual(["10 game s", MISSING]);
    const damage = main.flatMap((s) => s.rows).find((r) => r.label === "Health lost, total")!;
    expect(damage.cells[1].note).toBe("1 of 2 attempts");
  });
  it("lines attempts up by task, and shows a setting one run did not record", () => {
    const { attempts, setup } = compareRuns([
      run({ settings: { "World seed": "7" } }),
      run({ attempts: [attempt("Seed 2")] }),
    ]);
    expect(attempts.map((s) => s.title)).toEqual(["Seed 1", "Seed 2"]);
    expect(attempts[0].rows[0].cells.map((c) => c.text)).toEqual(["Success", "No such attempt"]);
    expect(setup).toEqual([{ label: "World seed", cells: [{ text: "7" }, { text: MISSING }] }]);
  });
});

describe("moved", () => {
  it("marks a change from 10% on, whichever way is better", () => {
    expect(moved(120, 100, true)).toEqual({ text: "▲ 20 (+20%)", tone: "worse" });
    expect(moved(120, 100, false).tone).toBe("better");
    expect(moved(80, 100, true)).toEqual({ text: "▼ 20 (−20%)", tone: "better" });
    expect(moved(105, 100, true)).toEqual({ text: "▲ 5 (+5%)" });
    expect(moved(3, 0, true)).toEqual({ text: "▲ 3", tone: "worse" });
    expect(moved(5, 5, true)).toEqual({ text: "same" });
    expect(moved(5, null, true)).toEqual({ text: "" });
  });
});

describe("verdict", () => {
  const done = (more: BuildStats = {}): BuildStats => ({
    result: "done",
    total_s: 600,
    per_minute: 20,
    events: 1,
    ...more,
  });
  it("is worse when a build no longer finishes, better when it does again", () => {
    const stalled = done({ result: "stalled" });
    expect(verdict(stalled, done())).toEqual({
      level: "worse",
      lines: ["Result: stalled, was done"],
    });
    expect(verdict(done(), stalled).level).toBe("better");
  });
  it("compares the time of two finished builds", () => {
    const slower = verdict(done({ total_s: 900 }), done());
    expect(slower.level).toBe("worse");
    expect(slower.lines[0]).toContain("15 min 0 s, was 10 min 0 s");
    expect(verdict(done({ total_s: 610 }), done())).toEqual({ level: "same", lines: [] });
  });
  it("compares how far two unfinished builds got", () => {
    const now = { result: "killed", placed: 50 };
    expect(verdict(now, { result: "killed", placed: 100 }).level).toBe("worse");
  });
  it("does not judge a running build, or one with nothing before it", () => {
    expect(verdict({ result: "running" }, done()).level).toBe("");
    expect(verdict(done(), undefined)).toEqual({ level: "", lines: [] });
  });
  it("is what the table says of each build", () => {
    const first: Build = { run: "1", build: "a", previous: null, stats: done() };
    const second: Build = { run: "2", build: "a", previous: "1", stats: done({ total_s: 900 }) };
    expect(buildChange(second, [second, first]).tone).toBe("worse");
    expect(buildChange(first, [second, first]).text).toBe("First run of this house");
    expect(buildChange({ ...first, build: null }, []).text).toBe("House not recorded");
    expect(buildChange({ ...second, stats: done() }, [first]).text).toBe(
      "No change of 10% or more",
    );
  });
});

describe("compareBuilds", () => {
  const now: BuildStats = {
    result: "done",
    events: 1,
    total_s: 900,
    cells: { correct: 90, missing: 10 },
    place_failed: { no_support: 2 },
    shortfall: { "minecraft:oak_planks": 3 },
  };
  it("shows each number, the earlier one and how it moved", () => {
    const sections = compareBuilds(now, { ...now, total_s: 600, place_failed: {} });
    expect(texts(sections, "Total")).toEqual(["15 min 0 s", "10 min 0 s", "▲ 5 min 0 s (+50%)"]);
    expect(tones(sections, "Total")).toEqual(["", "", "worse"]);
    expect(texts(sections, "no support")).toEqual(["2", "0", "▲ 2"]);
    expect(texts(sections, "Still short of")).toEqual(["3 oak planks", "3 oak planks", ""]);
  });
  it("does not call a reason zero in a log nobody read", () => {
    const sections = compareBuilds(now, { result: "done" });
    expect(texts(sections, "no support")).toEqual(["2", "—", ""]);
  });
  it("leaves out what neither run recorded, and stands alone without an earlier run", () => {
    const sections = compareBuilds(now);
    expect(texts(sections, "Correct")).toEqual(["90"]);
    expect(sections.map((s) => s.title)).not.toContain("Site");
  });
});

describe("small texts", () => {
  it("writes long times with hours", () => {
    expect(span(3725)).toBe("1 h 2 min 5 s");
    expect(span(59.6)).toBe("1 min 0 s");
  });
  it("says why a log has no numbers", () => {
    expect(logNote({ events: 5 })).toBe("");
    expect(logNote({ state: "pending" })).toBe("reading its log");
    expect(logNote({ state: "running" })).toContain("still");
    expect(logNote({ state: "unreadable" })).toContain("cannot be read");
    expect(logNote({ state: "no_log" })).toContain("gone");
  });
});
