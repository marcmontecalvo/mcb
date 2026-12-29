import { useEffect, useRef, useState, type PointerEvent } from "react";
import { Badge, Button } from "@homenet/ui";
import { api } from "./api";
import {
  carried,
  dimensionLabel,
  dimensionsOf,
  EVERYONE,
  feetCell,
  type Ground,
  groundPixels,
  hearts,
  inDimension,
  isEmpty,
  type Live,
  type LivePlayer,
  mapDots,
  SPANS,
  spanOf,
  surfaceQuery,
  type View,
  viewFor,
} from "./live";
import { SERVER_LABELS, SERVER_NAMES, type ServerName } from "./Watch";

const PLAYERS_MS = 2000;
const GROUND_MS = 5000;
const MAP = 480;

/** Loads a GET now and every `every` ms while the page is in view; null: nothing to
 * ask. An answer to an address no longer asked for is dropped. */
function usePolled<T>(url: string | null, every: number) {
  const [answer, setAnswer] = useState<{ url: string; value?: T; error?: string }>();
  useEffect(() => {
    if (!url) return;
    let stop = false;
    let busy = false;
    const load = async () => {
      if (busy || document.hidden) return;
      busy = true;
      try {
        const value = await api<T>(url);
        if (!stop) setAnswer({ url, value });
      } catch (error) {
        if (!stop) setAnswer({ url, error: (error as Error).message });
      } finally {
        busy = false;
      }
    };
    load();
    const timer = setInterval(load, every);
    document.addEventListener("visibilitychange", load);
    return () => {
      stop = true;
      clearInterval(timer);
      document.removeEventListener("visibilitychange", load);
    };
  }, [url, every]);
  return answer;
}

function GroundPicture({ ground }: { ground: Ground }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const image = new ImageData(ground.cells, ground.cells);
    image.data.set(groundPixels(ground));
    canvas.current?.getContext("2d")?.putImageData(image, 0, 0);
  }, [ground]);
  return (
    <canvas ref={canvas} className="live-ground" width={ground.cells} height={ground.cells} />
  );
}

/** The ground around the players, north up, with everyone on it. */
function LiveMap({
  server,
  players,
  dimension,
  view,
  eye,
}: {
  server: ServerName;
  players: LivePlayer[];
  dimension: string;
  view: View;
  eye: number | null;
}) {
  const asked = surfaceQuery(server, dimension, view, eye);
  const answer = usePolled<{ ground: Ground | null; note: string | null }>(asked, GROUND_MS);
  const [under, setUnder] = useState<number[] | null>(null);
  // The last picture stays until the next one is there, unless it is of another place.
  const ground = answer?.value?.ground;
  const drawn =
    ground &&
    ground.dimension === dimension &&
    ground.x === view.x &&
    ground.z === view.z &&
    ground.cells * ground.step === spanOf(view)
      ? ground
      : null;
  const note = answer?.error ?? answer?.value?.note;
  const point = (e: PointerEvent<SVGSVGElement>) => {
    const box = e.currentTarget.getBoundingClientRect();
    const block = (part: number, corner: number) => Math.floor(corner + part * spanOf(view));
    setUnder([
      block((e.clientX - box.left) / box.width, view.x),
      block((e.clientY - box.top) / box.height, view.z),
    ]);
  };
  return (
    <figure className="live-map">
      <div className="live-map-frame">
        {drawn && <GroundPicture ground={drawn} />}
        <svg
          viewBox={`0 0 ${MAP} ${MAP}`}
          role="img"
          aria-label={`Map of the ${dimensionLabel(dimension)} with the players on it, north up`}
          onPointerMove={point}
          onPointerLeave={() => setUnder(null)}
        >
          <text x={MAP / 2} y="14" className="live-map-n" textAnchor="middle">
            N
          </text>
          {mapDots(players, view, MAP).map((d) => {
            const left = d.x > MAP * 0.75;
            return (
              <g key={d.name} opacity={d.alive ? 1 : 0.45}>
                <circle
                  cx={d.x}
                  cy={d.y}
                  r={d.outside ? 4 : d.bot ? 5 : 7}
                  className={d.bot ? "dot-bot" : "dot-person"}
                />
                <text
                  x={d.x + (left ? -10 : 10)}
                  y={Math.min(MAP - 4, Math.max(12, d.y + 4))}
                  textAnchor={left ? "end" : "start"}
                  className="live-map-label"
                >
                  {d.name}
                  {d.outside ? " (further out)" : ""}
                </text>
              </g>
            );
          })}
        </svg>
      </div>
      <figcaption>
        {under ? `x ${under[0]}, z ${under[1]}` : `${spanOf(view)} blocks across`}
        {note
          ? ` · ${note}`
          : drawn && isEmpty(drawn)
            ? " · No ground here."
            : !answer
              ? " · Drawing the ground…"
              : ""}
      </figcaption>
    </figure>
  );
}

function PlayerTable({ players }: { players: LivePlayer[] }) {
  return (
    <div className="table-wrap live-players">
      <table className="live-table">
        <thead>
          <tr>
            <th>Player</th>
            <th>X, Y, Z</th>
            <th>Health</th>
            <th>Food</th>
            <th>Wearing</th>
            <th>Carrying</th>
          </tr>
        </thead>
        <tbody>
          {players.map((p) => {
            const { worn, held } = carried(p.inventory);
            return (
              <tr key={p.name} className={p.alive ? "" : "dead"}>
                <td>
                  {p.name} <Badge>{p.bot ? "bot" : "person"}</Badge>
                  {!p.alive && <Badge>down</Badge>}
                </td>
                <td>
                  {p.position ? feetCell(p.position).join(", ") : "–"}
                  {p.dimension && p.dimension !== "minecraft:overworld" && (
                    <small> {dimensionLabel(p.dimension)}</small>
                  )}
                </td>
                <td>{hearts(p.health)}</td>
                <td>{p.food ?? "–"}</td>
                <td>{worn.join(", ") || "–"}</td>
                <td>{held.join(", ") || "–"}</td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

/** Where everyone on a server is, on a map of the ground, how they are doing and what
 * they carry. It opens on the server of the running job, else on one that is running. */
export function LivePanel({
  states,
  jobServer,
}: {
  states: Record<ServerName, string>;
  jobServer: ServerName | null;
}) {
  const [chosen, setChosen] = useState<ServerName | null>(null);
  const [follow, setFollow] = useState(EVERYONE);
  const [span, setSpan] = useState(0);
  const [place, setPlace] = useState("");
  const [roofed, setRoofed] = useState(false);
  const server =
    chosen ?? jobServer ?? SERVER_NAMES.find((s) => states[s] === "running") ?? "lab";
  const answer = usePolled<Live>(`/api/live?server=${server}`, PLAYERS_MS);
  const live = answer?.value?.server === server ? answer.value : undefined;

  const players = live?.players ?? [];
  const dimensions = dimensionsOf(players);
  const followed = players.find((p) => p.name === follow);
  const dimension =
    followed?.dimension ??
    (dimensions.includes(place) ? place : dimensions[0]) ??
    "minecraft:overworld";
  const here = inDimension(players, dimension);
  const view = viewFor(here, follow, span);
  const head = (followed ?? here[0])?.position?.[1];
  const nether = dimension === "minecraft:the_nether";
  const eye = (roofed || nether) && head !== undefined ? Math.floor(head) + 1 : null;

  return (
    <div className="live-panel">
      <div className="live-tools">
        <div className="live-servers" role="group" aria-label="Server to show">
          {SERVER_NAMES.map((name) => (
            <Button
              key={name}
              variant={name === server ? "primary" : "secondary"}
              aria-pressed={name === server}
              onClick={() => setChosen(name)}
            >
              {SERVER_LABELS[name]}
            </Button>
          ))}
        </div>
        {view && (
          <>
            <label>
              Follow
              <select value={followed ? follow : EVERYONE} onChange={(e) => setFollow(e.target.value)}>
                <option value={EVERYONE}>Everyone</option>
                {players.map((p) => (
                  <option key={p.name}>{p.name}</option>
                ))}
              </select>
            </label>
            <label>
              Size
              <select value={span} onChange={(e) => setSpan(Number(e.target.value))}>
                <option value={0}>Fit</option>
                {SPANS.map((s) => (
                  <option key={s} value={s}>
                    {s} blocks
                  </option>
                ))}
              </select>
            </label>
            {!followed && dimensions.length > 1 && (
              <label>
                World
                <select value={dimension} onChange={(e) => setPlace(e.target.value)}>
                  {dimensions.map((d) => (
                    <option key={d} value={d}>
                      {dimensionLabel(d)}
                    </option>
                  ))}
                </select>
              </label>
            )}
            {!nether && (
              <label className="live-roof" title="Look down from head height, for caves and buildings">
                <input
                  type="checkbox"
                  checked={roofed}
                  onChange={(e) => setRoofed(e.target.checked)}
                />
                Look under roofs
              </label>
            )}
          </>
        )}
      </div>
      {answer?.error ? (
        <div className="empty">Couldn't read the server: {answer.error}</div>
      ) : !live ? (
        <div className="empty">Reading the {SERVER_LABELS[server].toLowerCase()}…</div>
      ) : !players.length ? (
        <div className="empty">
          {live.note || `Nobody is on the ${SERVER_LABELS[server].toLowerCase()} right now.`}
        </div>
      ) : (
        <div className="live-body">
          {view && (
            <LiveMap server={server} players={here} dimension={dimension} view={view} eye={eye} />
          )}
          <PlayerTable players={players} />
        </div>
      )}
    </div>
  );
}
