import { describe, expect, it } from "vitest";
import { carried, hearts, mapDots, type LivePlayer } from "./live";

const p = (name: string, position: number[] | null, bot = true): LivePlayer => ({
  name,
  bot,
  position,
  dimension: null,
  mode: "survival",
  alive: true,
  health: null,
  food: null,
  inventory: null,
});

describe("mapDots", () => {
  it("is empty with nobody to place", () => {
    expect(mapDots([])).toEqual([]);
    expect(mapDots([p("a", null)])).toEqual([]);
  });
  it("centres a lone player", () => {
    const [dot] = mapDots([p("a", [100, 64, -50])], 240, 16);
    expect(dot.x).toBeCloseTo(120);
    expect(dot.y).toBeCloseTo(120);
  });
  it("keeps north up and distances true on both axes", () => {
    const [west, east, north] = mapDots(
      [p("w", [0, 64, 0]), p("e", [40, 64, 0]), p("n", [20, 64, -40])],
      240,
      16,
    );
    expect(east.x - west.x).toBeCloseTo(208); // 40 blocks is the whole span
    expect(north.y).toBeLessThan(west.y); // smaller z is up
    expect(west.y - north.y).toBeCloseTo(208);
  });
  it("stays inside the map", () => {
    for (const d of mapDots([p("a", [0, 0, 0]), p("b", [500, 0, 300])], 240, 16)) {
      expect(d.x).toBeGreaterThanOrEqual(16);
      expect(d.x).toBeLessThanOrEqual(224);
      expect(d.y).toBeGreaterThanOrEqual(16);
      expect(d.y).toBeLessThanOrEqual(224);
    }
  });
});

describe("carried", () => {
  it("separates worn armor, head to feet, from what is held", () => {
    const r = carried([
      { slot: 36, item: "iron_boots", count: 1 },
      { slot: 0, item: "iron_sword", count: 1 },
      { slot: 39, item: "iron_helmet", count: 1 },
      { slot: 1, item: "arrow", count: 12 },
    ]);
    expect(r.worn).toEqual(["iron helmet", "iron boots"]);
    expect(r.held).toEqual(["arrow x12", "iron sword"]);
  });
  it("is empty for an unread inventory", () => {
    expect(carried(null)).toEqual({ worn: [], held: [] });
  });
});

describe("hearts", () => {
  it("shows hearts or a dash", () => {
    expect(hearts(14)).toBe("7.0 ♥");
    expect(hearts(null)).toBe("–");
  });
});
