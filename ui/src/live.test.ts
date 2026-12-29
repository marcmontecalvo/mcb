import { describe, expect, it } from "vitest";
import {
  carried,
  dimensionsOf,
  feetCell,
  type Ground,
  groundPixels,
  hearts,
  inDimension,
  isEmpty,
  type LivePlayer,
  mapDots,
  positionChoices,
  spanOf,
  surfaceQuery,
  viewFor,
} from "./live";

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

const at = (x: number, z: number) => p(`${x},${z}`, [x, 64, z]);

describe("viewFor", () => {
  const inside = (players: LivePlayer[], view = viewFor(players)!) =>
    mapDots(players, view, 100).every((d) => !d.outside);
  it("is nothing with nobody to show", () => {
    expect(viewFor([])).toBeNull();
    expect(viewFor([p("a", null)])).toBeNull();
  });
  it("shows a lone player's surroundings, block by block", () => {
    const view = viewFor([at(1000, -1000)])!;
    expect(view.step).toBe(1);
    expect(spanOf(view)).toBe(128);
    const [dot] = mapDots([at(1000, -1000)], view, 128);
    expect(Math.abs(dot.x - 64)).toBeLessThanOrEqual(8);
    expect(Math.abs(dot.y - 64)).toBeLessThanOrEqual(8);
  });
  it("grows until everybody fits, wherever they stand", () => {
    for (const far of [50, 90, 110, 200, 450, 900, 1700])
      for (const shift of [0, 7, 33, 101]) {
        const players = [at(shift, 0), at(shift + far, 40)];
        expect(inside(players), `${far} apart`).toBe(true);
      }
  });
  it("asks for at most 256 columns a side", () => {
    const view = viewFor([at(0, 0), at(900, 0)])!;
    expect(view.cells).toBe(256);
    expect(spanOf(view)).toBe(2048);
    expect(Number.isInteger(view.step) && Number.isInteger(view.x)).toBe(true);
  });
  it("stays put while somebody walks a few blocks", () => {
    expect(viewFor([at(100, 100)])).toEqual(viewFor([at(103, 98)]));
  });
  it("follows one player at the size asked for", () => {
    const players = [at(0, 0), p("far", [5000, 64, 5000])];
    const view = viewFor(players, "far", 64)!;
    expect(spanOf(view)).toBe(64);
    expect(mapDots(players, view, 64)[1].outside).toBe(false);
  });
  it("shows the first when they are too far apart, the rest on the rim", () => {
    const players = [at(0, 0), at(90000, 0)];
    const [near, far] = mapDots(players, viewFor(players)!, 100);
    expect(near.outside).toBe(false);
    expect(far).toMatchObject({ outside: true, x: 100 });
  });
  it("falls back to everyone when the one followed left", () => {
    expect(viewFor([at(0, 0)], "gone")).toEqual(viewFor([at(0, 0)]));
  });
});

describe("mapDots", () => {
  it("keeps north up and distances true", () => {
    const view = { x: 0, z: 0, cells: 64, step: 2 };
    const [a, b] = mapDots([at(32, 32), at(96, 64)], view, 256);
    expect([a.x, a.y]).toEqual([64, 64]);
    expect([b.x, b.y]).toEqual([192, 128]);
  });
});

describe("dimensions", () => {
  const there = (name: string, dimension: string) => ({ ...p(name, [0, 0, 0]), dimension });
  const players = [there("a", "minecraft:the_nether"), there("b", "minecraft:overworld"), there("c", "minecraft:overworld")];
  it("lists where people are, the busiest first", () => {
    expect(dimensionsOf(players)).toEqual(["minecraft:overworld", "minecraft:the_nether"]);
  });
  it("keeps to one of them", () => {
    expect(inDimension(players, "minecraft:the_nether").map((q) => q.name)).toEqual(["a"]);
  });
});

describe("the ground", () => {
  const ground = (bytes: number[]): Ground => ({
    dimension: "minecraft:overworld",
    x: 0,
    z: 0,
    cells: 2,
    step: 1,
    colors: [0, 0x7fb238],
    shades: [180, 220, 255],
    data: btoa(String.fromCharCode(...bytes)),
  });
  it("colours a cell by its map colour and shade, and leaves the unknown clear", () => {
    const pixels = groundPixels(ground([0, 6, 4, 1]));
    expect([...pixels.slice(0, 4)]).toEqual([0, 0, 0, 0]);
    expect([...pixels.slice(4, 8)]).toEqual([0x7f, 0xb2, 0x38, 255]);
    expect(pixels[8]).toBeLessThan(0x7f);
    expect([...pixels.slice(12)]).toEqual([0, 0, 0, 0]);
  });
  it("knows a picture with nothing on it", () => {
    expect(isEmpty(ground([0, 0, 0, 0]))).toBe(true);
    expect(isEmpty(ground([0, 0, 0, 6]))).toBe(false);
  });
  it("is asked for by server, dimension and view, with a height only under a roof", () => {
    const view = { x: -64, z: 0, cells: 128, step: 1 };
    expect(surfaceQuery("lab", "minecraft:overworld", view, null)).toBe(
      "/api/surface?server=lab&dimension=minecraft%3Aoverworld&x=-64&z=0&cells=128&step=1",
    );
    expect(surfaceQuery("lab", "minecraft:the_nether", view, 70)).toContain("&y=70");
  });
});

describe("feetCell", () => {
  it("is the block the feet are in, also below zero", () => {
    expect(feetCell([10.7, 64, -3.2])).toEqual([10, 64, -4]);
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

describe("positionChoices", () => {
  const bot = p("MCBot", [1, 64, 1]);
  const ann = p("Ann", [2, 64, 2], false);
  const bob = p("Bob", [3, 64, 3], false);
  it("takes the only person at once, whatever bots are there", () => {
    expect(positionChoices([bot, ann])).toEqual({ only: ann, choices: [] });
  });
  it("lets you choose among several people, or bots when nobody is there", () => {
    expect(positionChoices([bot, ann, bob])).toEqual({ only: null, choices: [ann, bob] });
    expect(positionChoices([bot])).toEqual({ only: null, choices: [bot] });
    expect(positionChoices([])).toEqual({ only: null, choices: [] });
  });
});
