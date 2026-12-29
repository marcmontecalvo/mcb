// Runs side by side: up to four finished runs measure by measure (GET /api/results
// `comparison`: mclab.dashboard_metrics.compare_data), and a house build against an
// earlier run of it (GET /api/builds `stats`: mclab.build_stats). Pure; ComparePanels.tsx
// draws the sections.

export type Tone = "" | "better" | "worse";
export type Cell = { text: string; note?: string; tone?: Tone };
export type Row = { label: string; cells: Cell[] };
export type Section = { title: string; rows: Row[] };

export const MAX_RUNS = 4;
const TICKS_PER_S = 20;
const MISSING = "Not recorded";

type Metric = { value: number | null; samples: number; out_of: number };
type Attempt = { key: string; label: string; status: string; reason: string } & Record<
  string,
  string | number | null
>;
export type Comparison = {
  metrics: Record<string, Metric>;
  attempts: Attempt[];
  counts: Record<string, number>;
  expected: number | null;
  failure_reasons: string[];
  tasks_known: boolean;
  task_key: string;
  settings: Record<string, string>;
};
export type Run = {
  stage?: string;
  status?: string;
  suite?: string;
  comparison?: Comparison | null;
};

const isNumber = (v: unknown): v is number => typeof v === "number" && Number.isFinite(v);
const words = (v: unknown) => String(v ?? "—").replace(/_/g, " ");
const plain = (label: string, values: (string | number)[]): Row => ({
  label,
  cells: values.map((v) => ({ text: String(v) })),
});

/** A recorded amount in its unit; "game s" is ticks. Never zero for what is missing. */
export function measured(value: unknown, unit = ""): string {
  if (!isNumber(value) || value < 0) return MISSING;
  const n = unit === "game s" ? value / TICKS_PER_S : value;
  const text = n.toLocaleString("en-US", { maximumFractionDigits: 2 });
  return unit ? `${text} ${unit}` : text;
}

// [section, metric, label, unit]
const METRICS: [string, string, string, string][] = [
  ["Time", "success_ticks", "Median time of the successes", "game s"],
  ["Time", "success_wall", "Median real time of the successes", "s"],
  ["Time", "ticks", "Total time, all attempts", "game s"],
  ["Health", "damage", "Health lost, total", "HP"],
  ["Health", "damage_mean", "Health lost, average per attempt", "HP"],
  ["Health", "damage_worst", "Health lost, worst attempt", "HP"],
  ["Health", "died", "Deaths", ""],
  ["Health", "disconnected", "Disconnects", ""],
  ["Blocks", "broken", "Blocks broken", "blocks"],
  ["Blocks", "placed", "Blocks placed", "blocks"],
  ["Blocks", "confirmed_places", "Placements the bot confirmed", "blocks"],
  ["Blocks", "confirmed_breaks", "Breaks the bot confirmed", "blocks"],
  ["Blocks", "blocks_spent", "Building blocks spent, pickups counted", "blocks"],
  ["Blocks", "kit_estimate", "Building blocks used, older estimate", "blocks"],
  ["Surroundings", "goal_distance", "Closest approach to the goal", "blocks"],
  ["Surroundings", "water_ticks", "Time in water", "game s"],
  ["Surroundings", "minimum_air", "Lowest air supply", "ticks"],
  ["Surroundings", "hostile_ticks", "Time near hostile mobs", "game s"],
  ["Surroundings", "peak_hostiles", "Most hostile mobs nearby", ""],
];
const LOWER_WINS = new Set(["success_ticks", "success_wall", "damage", "damage_mean", "damage_worst"]);
const KNOWN_OUTCOMES = ["success", "passed", "failed", "invalid", "interrupted"];
const ATTEMPT_FIELDS: [string, string, string][] = [
  ["Result", "status", ""],
  ["Reason", "reason", ""],
  ["Time", "ticks", "game s"],
  ["Health lost", "damage", "HP"],
  ["Blocks broken", "broken", "blocks"],
  ["Blocks placed", "placed", "blocks"],
  ["Placements the bot confirmed", "confirmed_places", "blocks"],
  ["Building blocks spent", "blocks_spent", "blocks"],
];

const passes = (d: Comparison) => (d.counts.success || 0) + (d.counts.passed || 0);

/** Two to four runs side by side. A lower value is marked better only when the runs
 * did the same recorded tasks, every attempt succeeded and nothing is missing. */
export function compareRuns(runs: Run[]): {
  sameTasks: boolean;
  main: Section[];
  attempts: Section[];
  setup: Row[];
} {
  const data = runs.map((r) => r.comparison!);
  const sameTasks =
    data.every((d) => d.tasks_known) && new Set(data.map((d) => d.task_key)).size === 1;
  const allPassed = data.every(
    (d) =>
      d.attempts.length > 0 &&
      (d.expected == null || d.expected === d.attempts.length) &&
      d.attempts.every((a) => ["Success", "Passed"].includes(a.status)),
  );
  const main: Section[] = [
    {
      title: "Outcome",
      rows: [
        plain("Stage", runs.map((r) => r.stage || "—")),
        plain("Run status", runs.map((r) => words(r.status))),
        plain("Attempts recorded", data.map((d) => d.attempts.length)),
        plain("Attempts planned", data.map((d) => d.expected ?? MISSING)),
        plain("Succeeded", data.map(passes)),
        ...["failed", "invalid", "interrupted"].map((k) =>
          plain(k[0].toUpperCase() + k.slice(1), data.map((d) => d.counts[k] || 0)),
        ),
        plain(
          "Success rate",
          data.map((d) =>
            d.attempts.length
              ? `${((100 * passes(d)) / Math.max(d.expected || 0, d.attempts.length)).toFixed(1)}%`
              : "No attempts",
          ),
        ),
        plain(
          "Other outcomes",
          data.map(
            (d) =>
              Object.entries(d.counts)
                .filter(([k]) => !KNOWN_OUTCOMES.includes(k))
                .map(([k, n]) => `${words(k)}: ${n}`)
                .join("; ") || "None",
          ),
        ),
        plain("Failure reasons", data.map((d) => d.failure_reasons.join("; ") || "None")),
      ],
    },
  ];
  for (const [title, key, label, unit] of METRICS) {
    const values = data.map((d) => d.metrics[key]);
    if (!values.some((v) => v?.samples)) continue;
    const complete = values.every((v) => v?.samples > 0 && v.samples === v.out_of);
    const judged = sameTasks && allPassed && complete && LOWER_WINS.has(key);
    const numbers = values.map((v) => v?.value ?? Infinity);
    const best = judged && new Set(numbers).size > 1 ? Math.min(...numbers) : null;
    if (main[main.length - 1].title !== title) main.push({ title, rows: [] });
    main[main.length - 1].rows.push({
      label,
      cells: values.map((v) => ({
        text: measured(v?.value, unit),
        tone: best !== null && v.value === best ? "better" : "",
        note: !v?.samples
          ? undefined
          : key.startsWith("success_")
            ? `${v.samples} succeeded`
            : v.samples < v.out_of
              ? `${v.samples} of ${v.out_of} attempts`
              : undefined,
      })),
    });
  }
  const cases = new Map<string, string>();
  for (const d of data) for (const a of d.attempts) if (!cases.has(a.key)) cases.set(a.key, a.label);
  const attempts = [...cases].map(([key, title]) => {
    const found = data.map((d) => d.attempts.find((a) => a.key === key));
    return {
      title,
      rows: ATTEMPT_FIELDS.map(([label, field, unit]) =>
        plain(
          label,
          found.map((a) =>
            !a ? "No such attempt" : unit ? measured(a[field], unit) : String(a[field] ?? MISSING),
          ),
        ),
      ),
    };
  });
  const names = [...new Set(data.flatMap((d) => Object.keys(d.settings)))];
  const setup = names.map((name) => plain(name, data.map((d) => d.settings[name] ?? MISSING)));
  return { sameTasks, main, attempts, setup };
}

// --- house builds: one run against an earlier one ------------------------------

type Counts = Record<string, number>;
export type BuildStats = {
  result?: string | null;
  state?: string;
  finished?: boolean;
  events?: unknown;
  total_s?: number | null;
  placed?: number | null;
  per_minute?: number | null;
  stall_reason?: string | null;
  phases_s?: Record<string, number | null>;
  cells?: Record<string, number | null>;
  site?: Record<string, string | number | null> | null;
  place_failed?: Counts;
  break_failed?: Counts;
  failures?: Counts;
  recoveries?: Counts;
  shortfall?: Counts;
  plan_status?: Counts;
  [key: string]: unknown;
};
export type Build = {
  run: string;
  build?: string | null;
  seed?: number | null;
  start?: number[] | null;
  previous?: string | null;
  stats: BuildStats;
};

const CHANGE = 10; // percent: less than this is no change worth a mark
const count = (n: number) => n.toLocaleString("en-US", { maximumFractionDigits: 1 });
export function span(seconds: number): string {
  const s = Math.max(0, Math.round(seconds));
  const h = Math.floor(s / 3600);
  return `${h ? `${h} h ` : ""}${Math.floor(s / 60) % 60} min ${s % 60} s`;
}
const tally = (o: Counts) =>
  Object.entries(o)
    .map(([k, n]) => `${n} ${words(k.replace("minecraft:", ""))}`)
    .join(", ") || "none";

/** How a number moved since the earlier run, marked from 10% on. */
export function moved(
  now: unknown,
  was: unknown,
  lowerIsBetter: boolean,
  show: (n: number) => string = count,
): Cell {
  if (!isNumber(now) || !isNumber(was)) return { text: "" };
  const d = now - was;
  if (!d) return { text: "same" };
  const percent = was ? Math.round((100 * d) / Math.abs(was)) : null;
  const text =
    `${d > 0 ? "▲" : "▼"} ${show(Math.abs(d))}` +
    (percent === null ? "" : ` (${d > 0 ? "+" : "−"}${Math.abs(percent)}%)`);
  if (percent !== null && Math.abs(percent) < CHANGE) return { text };
  return { text, tone: d < 0 === lowerIsBetter ? "better" : "worse" };
}

export type Verdict = { level: "" | "same" | "better" | "worse"; lines: string[] };

/** Did it get worse? Decided by the result, the total time and the blocks a minute. */
export function verdict(now?: BuildStats, was?: BuildStats): Verdict {
  if (!now || !was) return { level: "", lines: [] };
  if (now.result === "running") return { level: "", lines: ["This run is still going."] };
  const lines: string[] = [];
  const tones = new Set<Tone | undefined>();
  const done = (s: BuildStats) => s.result === "done";
  if (done(now) !== done(was)) tones.add(done(now) ? "better" : "worse");
  if (now.result !== was.result)
    lines.push(`Result: ${words(now.result)}, was ${words(was.result)}`);
  const judge = (label: string, change: Cell, a: string, b: string) => {
    if (!change.tone) return;
    tones.add(change.tone);
    lines.push(`${label}: ${a}, was ${b} ${change.text}`);
  };
  const n = (v: unknown, show = count) => (isNumber(v) ? show(v) : "—");
  judge(
    "Blocks a minute",
    moved(now.per_minute, was.per_minute, false),
    n(now.per_minute),
    n(was.per_minute),
  );
  if (done(now) && done(was))
    judge(
      "Total time",
      moved(now.total_s, was.total_s, true, span),
      n(now.total_s, span),
      n(was.total_s, span),
    );
  else if (!done(now) && !done(was))
    judge("House blocks", moved(now.placed, was.placed, false), n(now.placed), n(was.placed));
  const level = tones.has("worse") ? "worse" : tones.has("better") ? "better" : "same";
  return { level, lines };
}

/** What the table says of a build against the run before it. */
export function buildChange(build: Build, builds: Build[]): Cell {
  const before = builds.find((b) => b.run === build.previous);
  if (!before) return { text: build.build ? "First run of this house" : "House not recorded" };
  const { level, lines } = verdict(build.stats, before.stats);
  return {
    text: lines.join(" · ") || "No change of 10% or more",
    tone: level === "same" ? "" : level,
  };
}

/** Why a run's log has no numbers yet; empty when it has. */
export function logNote(s: BuildStats): string {
  if (s.events) return "";
  if (s.state === "pending") return "reading its log";
  if (s.state === "running") return "its log is still being written";
  if (s.state === "unreadable") return "its log cannot be read";
  return s.state === "no_log" ? "its log is gone" : "";
}

type Judge = "lower" | "higher" | "";

/** A build and an earlier one, with how each number moved. */
export function compareBuilds(now: BuildStats, was?: BuildStats): Section[] {
  const row = (
    label: string,
    get: (s: BuildStats) => unknown,
    better: Judge = "",
    show: (n: number) => string = count,
  ): Row => {
    const text = (v: unknown) => (v == null ? "—" : isNumber(v) ? show(v) : String(v));
    const cells: Cell[] = [{ text: text(get(now)) }];
    if (was) {
      cells.push({ text: text(get(was)) });
      cells.push(better ? moved(get(now), get(was), better === "lower", show) : { text: "" });
    }
    return { label, cells };
  };
  const time = (label: string, get: (s: BuildStats) => unknown) => row(label, get, "lower", span);
  // A reason that never came up in a read log is 0, in an unread one it is unknown.
  const reasons = (title: string, key: "place_failed" | "break_failed" | "failures"): Section => ({
    title,
    rows: [...new Set([now, was].flatMap((s) => Object.keys(s?.[key] || {})))].map((r) =>
      row(words(r), (s) => (s[key] ? s[key]![r] || 0 : null), "lower"),
    ),
  });
  const sections: Section[] = [
    {
      title: "Result",
      rows: [
        row("Result", (s) => words(s.result) + (s.stall_reason ? `: ${s.stall_reason}` : "")),
        row("Last stage", (s) => s.stage),
        row("Supply chests", (s) => (s.supplied == null ? null : s.supplied ? "yes" : "no")),
        row("Gathering ended", (s) => s.gather_stop),
      ],
    },
    {
      title: "Time",
      rows: [
        time("Total", (s) => s.total_s),
        time("Gathering and crafting", (s) => s.phases_s?.gather),
        time("Clearing trees", (s) => s.phases_s?.trees),
        time("Preparing the site", (s) => s.phases_s?.site),
        time("Building", (s) => s.phases_s?.building),
        time("Longest wait between blocks", (s) => s.longest_gap_s),
        row("That wait began at", (s) => s.longest_gap_at_s, "", span),
      ],
    },
    {
      title: "Blocks",
      rows: [
        row("House blocks placed (estimate)", (s) => s.placed, "higher"),
        row("House blocks a minute (estimate)", (s) => s.per_minute, "higher"),
        row("All placements that worked", (s) => s.places_ok),
        row("Breaks that worked", (s) => s.breaks_ok),
      ],
    },
    {
      title: "The house at the end",
      rows: [
        row("Correct", (s) => s.cells?.correct, "higher"),
        row("Missing", (s) => s.cells?.missing, "lower"),
        row("Wrong", (s) => s.cells?.wrong, "lower"),
        row("Unknown", (s) => s.cells?.unknown, "lower"),
      ],
    },
    {
      title: "Site",
      rows: [
        row("Result", (s) => s.site?.stop),
        row("Cells cleared", (s) => s.site?.cleared),
        row("Cells filled", (s) => s.site?.filled),
        row("Cells blocked", (s) => s.site?.blocked, "lower"),
        row("Trees felled", (s) => s.site?.trees),
      ],
    },
    {
      title: "Stalls",
      rows: [
        row("Stalls", (s) => s.stalls, "lower"),
        row("Recoveries", (s) => (s.recoveries ? tally(s.recoveries) : null)),
        row("Build steps", (s) => s.steps),
      ],
    },
    reasons("Placements the body refused", "place_failed"),
    reasons("Breaks the body refused", "break_failed"),
    reasons("Cells the builder gave up on", "failures"),
    {
      title: "Route planning",
      rows: [
        row("Plans finished", (s) => s.plans),
        row("Incomplete plans", (s) => s.plans_incomplete),
        row("Unreachable", (s) => (s.plan_status ? s.plan_status.unreachable || 0 : null), "lower"),
        row("Largest search (nodes)", (s) => s.plan_expanded_max),
      ],
    },
    {
      title: "Materials",
      rows: [
        row("Refill trips", (s) => s.refills, "lower"),
        row("Still short of", (s) => (s.shortfall ? tally(s.shortfall) : null)),
      ],
    },
  ];
  // A row neither run recorded, and a section left with none, says nothing.
  return sections
    .map((s) => ({
      ...s,
      rows: s.rows.filter((r) => r.cells.slice(0, was ? 2 : 1).some((c) => c.text !== "—")),
    }))
    .filter((s) => s.rows.length);
}
