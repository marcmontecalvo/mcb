// The live map's data: GET /api/live players, which ground to show (GET /api/surface),
// its picture, where everyone is on it, and a short summary of what each one carries. Pure, so it is tested without a browser.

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
export type Live = { server: string; players: LivePlayer[]; note: string | null };

/** The ground from above, as the server paints it: `data` is base64, a byte a cell, rows
 * from the north, each `colour << 2 | shade`; 0 is not loaded, or nothing there. */
export type Ground = {
  dimension: string;
  x: number;
  z: number;
  cells: number;
  step: number;
  colors: number[];
  shades: number[];
  data: string;
};
/** A square of the world: its north-west corner and its size, `cells` columns of
 * `step` blocks a side. */
export type View = { x: number; z: number; cells: number; step: number };

export const EVERYONE = "";
export const SPANS = [64, 128, 256, 512, 1024, 2048]; // blocks across
const MAX_CELLS = 256; // as SurfaceMap.MAX_CELLS in the mod
const MARGIN = 16;

export const spanOf = (view: View) => view.cells * view.step;

const placed = (players: LivePlayer[]) =>
  players.filter(
    (p) =>
      Array.isArray(p.position) &&
      p.position.length >= 3 &&
      p.position.every(Number.isFinite),
  );

/** The dimensions with somebody in them, the one with the most players first. */
export function dimensionsOf(players: LivePlayer[]): string[] {
  const count = new Map<string, number>();
  for (const p of placed(players))
    if (p.dimension) count.set(p.dimension, (count.get(p.dimension) ?? 0) + 1);
  return [...count].sort((a, b) => b[1] - a[1]).map(([name]) => name);
}

/** "minecraft:the_nether" -> "the nether". */
export const dimensionLabel = (id: string) => id.replace(/^.*:/, "").replace(/_/g, " ");

export const inDimension = (players: LivePlayer[], dimension: string) =>
  placed(players).filter((p) => !p.dimension || p.dimension === dimension);

/** The square to show: around the one followed, else around everyone, `span` blocks
 * across, or with 0 the smallest size that holds them. Players too far apart for the
 * largest size are shown from the first of them. The corner moves in steps of an
 * eighth, so the ground stays put while somebody walks about. Null with nobody there. */
export function viewFor(players: LivePlayer[], follow = EVERYONE, span = 0): View | null {
  const all = placed(players);
  const followed = all.filter((p) => p.name === follow);
  let shown = followed.length ? followed : all;
  if (!shown.length) return null;
  const extent = (axis: number) => {
    const at = shown.map((p) => p.position![axis]);
    return [Math.min(...at), Math.max(...at)];
  };
  const wide = () =>
    Math.max(...[0, 2].map((axis) => extent(axis)[1] - extent(axis)[0])) + 2 * MARGIN;
  // An eighth of room: the corner's steps must not push anybody off the edge.
  const holds = (size: number) => size * 0.875 >= wide();
  if (!holds(SPANS[SPANS.length - 1])) shown = shown.slice(0, 1);
  const size =
    span || (followed.length ? 128 : SPANS.find((s) => s >= 128 && holds(s))!);
  const step = Math.max(1, size / MAX_CELLS);
  const snap = size / 8;
  const corner = (axis: number) => {
    const [low, high] = extent(axis);
    return Math.round(((low + high) / 2 - size / 2) / snap) * snap;
  };
  return { x: corner(0), z: corner(2), cells: size / step, step };
}

export type Dot = {
  name: string;
  bot: boolean;
  alive: boolean;
  x: number;
  y: number;
  /** Beyond the edge: drawn on the rim, in that direction. */
  outside: boolean;
};

/** Everyone on a size x size picture of the view, north up (z grows downward). */
export function mapDots(players: LivePlayer[], view: View, size: number): Dot[] {
  const scale = size / spanOf(view);
  const rim = (v: number) => Math.min(size, Math.max(0, v));
  return placed(players).map((p) => {
    const x = (p.position![0] - view.x) * scale;
    const y = (p.position![2] - view.z) * scale;
    return {
      name: p.name,
      bot: p.bot,
      alive: p.alive,
      x: rim(x),
      y: rim(y),
      outside: x < 0 || y < 0 || x > size || y > size,
    };
  });
}

/** The ground's pixels, RGBA, one a cell; clear where there is nothing to show. */
export function groundPixels(ground: Ground): Uint8ClampedArray {
  const cells = atob(ground.data);
  const out = new Uint8ClampedArray(ground.cells * ground.cells * 4);
  for (let i = 0; i < cells.length; i++) {
    const cell = cells.charCodeAt(i);
    if (cell >> 2 === 0) continue;
    const color = ground.colors[cell >> 2] ?? 0;
    const light = (ground.shades[cell & 3] ?? 255) / 255;
    out[i * 4] = ((color >> 16) & 255) * light;
    out[i * 4 + 1] = ((color >> 8) & 255) * light;
    out[i * 4 + 2] = (color & 255) * light;
    out[i * 4 + 3] = 255;
  }
  return out;
}

export const isEmpty = (ground: Ground) => /^A*=*$/.test(ground.data);

/** The query for the ground of a view. The Nether has a roof, so there, and wherever
 * asked, it is seen from `y`, the height of somebody's head. */
export function surfaceQuery(
  server: string,
  dimension: string,
  view: View,
  y: number | null,
): string {
  const query = new URLSearchParams({
    server,
    dimension,
    x: String(view.x),
    z: String(view.z),
    cells: String(view.cells),
    step: String(view.step),
  });
  if (y !== null) query.set("y", String(y));
  return `/api/surface?${query}`;
}

/** The block a player's feet are in, for a start position field. */
export const feetCell = (position: number[]): number[] => position.slice(0, 3).map(Math.floor);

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

/** Whose position to offer for a position field: the only person on the server is taken
 * at once; several people, or only bots, are a choice. */
export function positionChoices(players: LivePlayer[]): {
  only: LivePlayer | null;
  choices: LivePlayer[];
} {
  const there = placed(players);
  const people = there.filter((p) => !p.bot);
  return people.length === 1
    ? { only: people[0], choices: [] }
    : { only: null, choices: people.length ? people : there };
}
