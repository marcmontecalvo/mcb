// The live match panel's data: GET /api/arena/live players, a top-down map projection
// and a short summary of what a bot carries. Pure, so it is tested without a browser.

export type Stack = { slot: number | null; item: string; count: number; damage?: number };
export type LivePlayer = {
  name: string;
  bot: boolean;
  position: number[] | null;
  dimension: string | null;
  mode: string | null;
  alive: boolean;
  health: number | null;
  food: number | null;
  inventory: Stack[] | null;
};
export type Live = { players: LivePlayer[]; note: string | null };

export type Dot = { name: string; bot: boolean; alive: boolean; x: number; y: number };

/** Players placed on a size x size map, north up (z grows downward), with the bounds
 * padded so a lone player or a tight cluster still has room. Players with no position
 * are left out. A square scale keeps distances true. */
export function mapDots(players: LivePlayer[], size = 240, pad = 16): Dot[] {
  const placed = players.filter(
    (p) => Array.isArray(p.position) && p.position.length >= 3 && p.position.every(Number.isFinite),
  );
  if (!placed.length) return [];
  const xs = placed.map((p) => p.position![0]);
  const zs = placed.map((p) => p.position![2]);
  const minX = Math.min(...xs);
  const minZ = Math.min(...zs);
  const span = Math.max(Math.max(...xs) - minX, Math.max(...zs) - minZ, 8);
  const scale = (size - 2 * pad) / span;
  const spareX = (span - (Math.max(...xs) - minX)) / 2;
  const spareZ = (span - (Math.max(...zs) - minZ)) / 2;
  return placed.map((p) => ({
    name: p.name,
    bot: p.bot,
    alive: p.alive,
    x: pad + (p.position![0] - minX + spareX) * scale,
    y: pad + (p.position![2] - minZ + spareZ) * scale,
  }));
}

const ARMOR_SLOTS = [39, 38, 37, 36]; // head, chest, legs, feet

/** "iron_sword" -> "iron sword". */
export const itemLabel = (item: string) => item.replace(/_/g, " ");

/** What a bot wears (armor slots, head to feet) and what else it carries, as
 * "name xN" for a stack, sorted by name. */
export function carried(inventory: Stack[] | null): { worn: string[]; held: string[] } {
  const stacks = inventory ?? [];
  const worn = ARMOR_SLOTS.map((slot) => stacks.find((s) => s.slot === slot))
    .filter((s): s is Stack => !!s)
    .map((s) => itemLabel(s.item));
  const held = stacks
    .filter((s) => !ARMOR_SLOTS.includes(s.slot ?? -1))
    .map((s) => (s.count > 1 ? `${itemLabel(s.item)} x${s.count}` : itemLabel(s.item)))
    .sort();
  return { worn, held };
}

/** Health as hearts text, "7.0 / 10" style, or a dash when unknown. */
export const hearts = (health: number | null) =>
  health === null || health === undefined ? "–" : `${(health / 2).toFixed(1)} ♥`;
