import { useEffect, useState } from "react";
import { Badge } from "@homenet/ui";
import { api } from "./api";
import { carried, hearts, mapDots, type Live } from "./live";

const POLL_MS = 2000;
const MAP = 240;

/** Where everyone in the arena is, how they are doing and what the bots carry:
 * polls GET /api/arena/live while mounted. */
export function LivePanel() {
  const [live, setLive] = useState<Live | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  useEffect(() => {
    let stop = false;
    const load = async () => {
      try {
        const next = await api<Live>("/api/arena/live");
        if (!stop) {
          setLive(next);
          setFailed(null);
        }
      } catch (error) {
        if (!stop) setFailed(String(error));
      }
    };
    load();
    const timer = setInterval(load, POLL_MS);
    return () => {
      stop = true;
      clearInterval(timer);
    };
  }, []);

  if (failed) return <div className="empty">Couldn't read the arena: {failed}</div>;
  if (!live) return <div className="empty">Reading the arena…</div>;
  if (!live.players.length)
    return <div className="empty">{live.note || "Nobody is in the arena right now."}</div>;

  const dots = mapDots(live.players, MAP);
  return (
    <div className="live-panel">
      <svg
        className="live-map"
        viewBox={`0 0 ${MAP} ${MAP}`}
        role="img"
        aria-label="Top-down map of the players, north up"
      >
        <rect x="0" y="0" width={MAP} height={MAP} className="live-map-bg" />
        <text x={MAP / 2} y="11" className="live-map-n" textAnchor="middle">
          N
        </text>
        {dots.map((d) => (
          <g key={d.name} opacity={d.alive ? 1 : 0.35}>
            <circle cx={d.x} cy={d.y} r={d.bot ? 5 : 7} className={d.bot ? "dot-bot" : "dot-person"} />
            <text x={d.x + 9} y={d.y + 4} className="live-map-label">
              {d.name}
            </text>
          </g>
        ))}
      </svg>
      <table className="live-table">
        <thead>
          <tr>
            <th>Player</th>
            <th>Position</th>
            <th>Health</th>
            <th>Food</th>
            <th>Wearing</th>
            <th>Carrying</th>
          </tr>
        </thead>
        <tbody>
          {live.players.map((p) => {
            const { worn, held } = carried(p.inventory);
            return (
              <tr key={p.name} className={p.alive ? "" : "dead"}>
                <td>
                  {p.name} <Badge>{p.bot ? "bot" : "person"}</Badge>
                  {!p.alive && <Badge>down</Badge>}
                </td>
                <td>{p.position ? p.position.map((n) => Math.round(n)).join(", ") : "–"}</td>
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
