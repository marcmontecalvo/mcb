import { expect, test } from "vitest";
import { clock, compareUrl, progress, type Saved, sameText, type SideBySide } from "./saved";

const run: Saved = {
  run: "20261119T133618892664Z",
  short: "1119-133618",
  name: null,
  note: null,
  label: "tower, 3 bots",
  task: "build:tower",
  checkout: "mcb",
  outcome: "fail",
  started_at: null,
  duration_s: 0,
  placed: 0,
  total: 50,
};

test("zero is shown as zero and what is missing as a dash", () => {
  expect([clock(0), clock(null), clock(61.4), clock(4074)]).toEqual(["0:00", "—", "1:01", "1:07:54"]);
  expect(progress(run)).toBe("0 of 50 (0%)");
  expect(progress({ ...run, placed: null })).toBe("—");
});

test("a build with one block missing is not 100% done", () => {
  expect(progress({ ...run, placed: 1226, total: 1227 })).toBe("1,226 of 1,227 (99%)");
});

test("the older run is the one the newer is held against", () => {
  expect(compareUrl(["20261120T1Z", "20261119T1Z"])).toBe(
    "/api/runs/compare?run=20261119T1Z&run=20261120T1Z",
  );
});

test("the settings that are the same are counted", () => {
  const side = { same_settings: 63, sections: [{ title: "Setup", rows: [] }] } as unknown as SideBySide;
  expect(sameText(side)).toBe("Nothing was set differently. 63 settings are the same.");
  side.sections[0].rows.push({ label: "bots", cells: [] });
  expect(sameText(side)).toBe("63 other settings are the same.");
});
