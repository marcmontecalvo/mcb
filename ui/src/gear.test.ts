import { describe, expect, it } from "vitest";
import { gearOf, gearSubjects, pruneGear, withKit } from "./gear";

const roster = [
  { name: "MCBot", team: "red", op: false },
  { name: "MCBot2", team: "red", op: false },
  { name: "Ann", team: "blue", op: true },
];

describe("gear", () => {
  it("lists the teams in play, once each, and the players", () => {
    expect(gearSubjects("team_kits", roster)).toEqual(["red", "blue"]);
    expect(gearSubjects("player_kits", roster)).toEqual(["MCBot", "MCBot2", "Ann"]);
    expect(gearSubjects("team_kits", [{ name: "A", team: null, op: false }])).toEqual([]);
  });

  it("reads only name -> kit text from a stored map", () => {
    expect(gearOf({ red: "tank", blue: "", x: 3 })).toEqual({ red: "tank" });
    expect(gearOf(null)).toEqual({});
    expect(gearOf(["tank"])).toEqual({});
  });

  it("sets, replaces and clears a kit, and is null once none is left", () => {
    const one = withKit({}, "red", "tank");
    expect(one).toEqual({ red: "tank" });
    expect(withKit(one!, "blue", "archer")).toEqual({ red: "tank", blue: "archer" });
    expect(withKit(one!, "red", "")).toBeNull();
  });

  it("drops gear for a team or player that left, keeping the same map when nobody did", () => {
    const map = { Ann: "tank", Gone: "archer" };
    expect(pruneGear(map, ["MCBot", "ann"])).toEqual({ Ann: "tank" });
    const same = { Ann: "tank" };
    expect(pruneGear(same, ["Ann"])).toBe(same);
    expect(pruneGear({ Gone: "x" }, ["Ann"])).toBeNull();
  });
});
