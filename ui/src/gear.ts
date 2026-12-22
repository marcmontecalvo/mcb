// Gear for a match: a library kit (the Arena kits page) for each team or each
// player. The run keeps two maps, `team_kits` (team -> kit id) and `player_kits`
// (name -> kit id); only one of them is used, and one a player or team has left
// is dropped so the run never names someone who is not playing.
import type { Slot } from "./forms";

export type GearKind = "team_kits" | "player_kits" | "player_roles";
export type GearMap = Record<string, string>;

/** What the map is about: the teams in play (in roster order) or the players. */
export function gearSubjects(kind: GearKind, roster: Slot[]): string[] {
  if (kind !== "team_kits") return roster.map((p) => p.name).filter(Boolean);
  const teams: string[] = [];
  for (const p of roster) if (p.team && !teams.includes(p.team)) teams.push(p.team);
  return teams;
}

/** A stored map as a plain name -> kit map (anything else is no gear). */
export function gearOf(value: unknown): GearMap {
  if (!value || typeof value !== "object" || Array.isArray(value)) return {};
  return Object.fromEntries(
    Object.entries(value as Record<string, unknown>).filter(
      (e): e is [string, string] => typeof e[1] === "string" && e[1] !== "",
    ),
  );
}

/** The map with one kit set, or cleared (an empty kit); null once nothing is left. */
export function withKit(map: GearMap, who: string, kit: string): GearMap | null {
  const next = { ...map };
  if (kit) next[who] = kit;
  else delete next[who];
  return Object.keys(next).length ? next : null;
}

/** The map without anyone who is not a subject any more; the same map when nobody left. */
export function pruneGear(map: GearMap, subjects: string[]): GearMap | null {
  const keep = Object.entries(map).filter(([who]) =>
    subjects.some((s) => s.toLowerCase() === who.toLowerCase()),
  );
  if (keep.length === Object.keys(map).length) return Object.keys(map).length ? map : null;
  return keep.length ? Object.fromEntries(keep) : null;
}
