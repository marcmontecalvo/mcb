// The saved runs of every checkout (GET /api/runs, mclab.dashboard_records). Pure;
// SavedRuns.tsx draws them.
import type { Section } from "./compare";

export type Saved = {
  run: string;
  short: string;
  name: string | null;
  note: string | null;
  label: string;
  task: string | null;
  checkout: string;
  outcome: string;
  started_at: string | null;
  duration_s: number | null;
  placed: number | null;
  total: number | null;
};
export type Listing = { runs: Saved[]; total: number; unreadable: string[] };
export type SideBySide = {
  runs: { run: string; short: string; name: string | null; label: string }[];
  same_task: boolean;
  why_not: string | null;
  same_settings: number;
  notes: string[];
  sections: Section[];
};

/** Seconds as a clock; a dash is not recorded, never zero. */
export function clock(seconds: number | null): string {
  if (seconds === null) return "—";
  const s = Math.round(seconds);
  const two = (n: number) => String(n).padStart(2, "0");
  const minutes = Math.floor(s / 60);
  return minutes < 60
    ? `${minutes}:${two(s % 60)}`
    : `${Math.floor(minutes / 60)}:${two(minutes % 60)}:${two(s % 60)}`;
}

/** Blocks done; 100% only when all of them are. */
export function progress(run: Saved): string {
  if (run.placed === null || !run.total) return "—";
  const share = Math.floor((100 * run.placed) / run.total);
  return `${run.placed.toLocaleString("en-US")} of ${run.total.toLocaleString("en-US")} (${share}%)`;
}

export const tone = (outcome: string) =>
  outcome === "pass" ? "ready" : outcome === "running" ? "working" : "attention";

/** The address of a comparison; the oldest run comes first, the others are held against it. */
export function compareUrl(runs: string[]): string {
  return "/api/runs/compare?" + [...runs].sort().map((r) => `run=${encodeURIComponent(r)}`).join("&");
}

/** What the setup section leaves out, said under its table. */
export function sameText(side: SideBySide): string {
  const setup = side.sections.find((s) => s.title === "Setup");
  const same = side.same_settings;
  const count = same === 1 ? "1 other setting is" : `${same} ${setup?.rows.length ? "other " : ""}settings are`;
  return `${setup?.rows.length ? "" : "Nothing was set differently. "}${count} the same.`;
}
