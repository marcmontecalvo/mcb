// Past results and house builds as tables; a row opens its full summary.
import { useEffect, useState } from "react";
import { Badge, Button, Card } from "@homenet/ui";
import { api } from "./api";
import { buildRow, conversionText, resultRow, type Conversion } from "./forms";
import { Scenarios } from "./Scenarios.jsx";

type Rec = Record<string, unknown>;
const PAGE = 40;
const when = (d: Date | null) =>
  d ? d.toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" }) : "—";

function Detail({ path }: { path: string }) {
  const [value, setValue] = useState<unknown>(null);
  const [error, setError] = useState("");
  useEffect(() => {
    api(`/api/detail?path=${encodeURIComponent(path)}`).then(setValue, (e) =>
      setError(String(e.message)),
    );
  }, [path]);
  if (error) return <p className="field-error">{error}</p>;
  if (!value) return <p>Loading…</p>;
  return (
    <>
      <p>
        File: <code>{path}</code>
      </p>
      <pre className="detail">{JSON.stringify(value, null, 2)}</pre>
    </>
  );
}

function ConvertSchematic() {
  const [files, setFiles] = useState<string[]>([]);
  const [file, setFile] = useState("");
  const [busy, setBusy] = useState(false);
  const [text, setText] = useState("");
  const [error, setError] = useState("");
  useEffect(() => {
    api<{ companion?: { schematics?: string[] } }>("/api/catalog").then(
      (c) => {
        const list = c.companion?.schematics || [];
        setFiles(list);
        setFile((f) => f || list[0] || "");
      },
      (e) => setError(String(e.message)),
    );
  }, []);
  async function convert() {
    setBusy(true);
    setError("");
    try {
      setText(conversionText(await api<Conversion>("/api/convert", "POST", { file })));
    } catch (e) {
      setText("");
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Card
      className="panel"
      title="Convert a schematic"
      description="Turn a .litematic into a build file the Build job can place, with its material list."
    >
      {files.length === 0 ? (
        <div className="empty">No .litematic files in builds/ or tests/fixtures/schematics.</div>
      ) : (
        <div className="history-tools">
          <select aria-label="Schematic" value={file} onChange={(e) => setFile(e.target.value)}>
            {files.map((f) => (
              <option key={f}>{f}</option>
            ))}
          </select>
          <Button variant="secondary" disabled={busy || !file} onClick={convert}>
            {busy ? "Converting…" : "Convert"}
          </Button>
        </div>
      )}
      {error && <p className="field-error">{error}</p>}
      {text && <pre className="detail">{text}</pre>}
    </Card>
  );
}

type DesignOptions = {
  floors: string[];
  walls: string[];
  covers: string[];
  limits: Record<string, [number, number]>;
  defaults: Record<string, string | number>;
};

function DesignArena() {
  const [options, setOptions] = useState<DesignOptions | null>(null);
  const [form, setForm] = useState<Record<string, string | number>>({});
  const [busy, setBusy] = useState(false);
  const [note, setNote] = useState("");
  const [error, setError] = useState("");
  useEffect(() => {
    api<DesignOptions>("/api/arenas/design").then(
      (o) => {
        setOptions(o);
        setForm(o.defaults);
      },
      (e) => setError(String(e.message)),
    );
  }, []);
  if (!options) return error ? <p className="field-error">{error}</p> : null;
  const set = (key: string, value: string | number) => setForm({ ...form, [key]: value });
  const number = (key: string, label: string) => (
    <label>
      {label} ({options.limits[key][0]}�{options.limits[key][1]}){" "}
      <input
        aria-label={label}
        type="number"
        value={form[key] ?? ""}
        onChange={(e) => set(key, Number(e.target.value))}
      />
    </label>
  );
  const pick = (key: string, label: string, values: string[]) => (
    <label>
      {label}{" "}
      <select aria-label={label} value={String(form[key] ?? "")} onChange={(e) => set(key, e.target.value)}>
        {values.map((v) => (
          <option key={v}>{v}</option>
        ))}
      </select>
    </label>
  );
  async function create() {
    setBusy(true);
    setError("");
    setNote("");
    try {
      const made = await api<{ name: string; path: string; size: number[] }>("/api/arenas", "POST", form);
      setNote(`Saved ${made.path} (${made.size.join("�")}). It is in the arena list now.`);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Card
      className="panel"
      title="Design an arena"
      description="Make a new fighting layout from a few numbers: two teams on opposite ends, mob spawns in the middle, cover, and a spectator gallery behind glass."
    >
      <div className="history-tools">
        <label>
          Name{" "}
          <input
            aria-label="Arena name"
            placeholder="lowercase_letters_and_digits"
            value={String(form.name ?? "")}
            onChange={(e) => set("name", e.target.value)}
          />
        </label>
        {number("width", "Width")}
        {number("depth", "Depth")}
        {number("height", "Height")}
        {number("per_team", "Players per team")}
        {number("mobs", "Mobs")}
        {pick("cover", "Cover", options.covers)}
        {pick("floor", "Floor", options.floors)}
        {pick("wall", "Walls", options.walls)}
        <Button variant="secondary" disabled={busy || !form.name} onClick={create}>
          {busy ? "Saving�" : "Create arena"}
        </Button>
      </div>
      {error && <p className="field-error">{error}</p>}
      {note && <p>{note}</p>}
    </Card>
  );
}

export function History() {
  const [view, setView] = useState<"results" | "scenarios">("results");
  const [results, setResults] = useState<Rec[] | null>(null);
  const [builds, setBuilds] = useState<Rec[] | null>(null);
  const [error, setError] = useState("");
  const [filter, setFilter] = useState("");
  const [shown, setShown] = useState(PAGE);
  const [open, setOpen] = useState("");
  const load = () => {
    setError("");
    Promise.all([api<Rec[]>("/api/results"), api<Rec[]>("/api/builds")]).then(
      ([r, b]) => {
        setResults(r);
        setBuilds(b);
      },
      (e) => setError(String(e.message)),
    );
  };
  useEffect(() => {
    load();
  }, []);
  const rows = (results || [])
    .map((r) => ({ raw: r, ...resultRow(r) }))
    .filter((r) =>
      `${r.what} ${r.raw.body ?? ""} ${r.raw.status ?? ""}`
        .toLowerCase()
        .includes(filter.toLowerCase()),
    );
  return (
    <div className="history">
      <div className="history-tools">
        <Button
          variant={view === "results" ? "primary" : "secondary"}
          onClick={() => setView("results")}
        >
          Results & builds
        </Button>
        <Button
          variant={view === "scenarios" ? "primary" : "secondary"}
          onClick={() => setView("scenarios")}
        >
          Scenarios & comparison
        </Button>
      </div>
      {view === "scenarios" ? (
        <Scenarios />
      ) : (
        <>
          {error && <p className="field-error">{error}</p>}
      <Card className="panel" title="Results" description="Every finished run, newest first. Click a row for its full summary.">
        <div className="history-tools">
          <input
            aria-label="Filter results"
            placeholder="Filter, e.g. arena, crafting, failed"
            value={filter}
            onChange={(e) => {
              setFilter(e.target.value);
              setShown(PAGE);
            }}
          />
          <Button variant="secondary" onClick={load}>
            Refresh
          </Button>
        </div>
        {results === null ? (
          <p>Loading…</p>
        ) : rows.length === 0 ? (
          <div className="empty">No results{filter ? " match that filter" : " yet"}.</div>
        ) : (
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>When</th>
                  <th>What</th>
                  <th>Who</th>
                  <th>Outcome</th>
                  <th>Median time</th>
                </tr>
              </thead>
              <tbody>
                {rows.slice(0, shown).map((r) => {
                  const id = String(r.raw.id || r.path);
                  return [
                    <tr
                      key={id}
                      className={"clickable" + (open === id ? " open" : "")}
                      tabIndex={0}
                      onClick={() => setOpen(open === id ? "" : id)}
                      onKeyDown={(e) => {
                        if (e.key === "Enter") setOpen(open === id ? "" : id);
                      }}
                    >
                      <td>{when(r.when)}</td>
                      <td>{r.what || "—"}</td>
                      <td>{String(r.raw.body ?? "")}</td>
                      <td>
                        <Badge tone={r.passed ? "ready" : "attention"}>
                          {String(r.raw.status ?? "unknown")}
                        </Badge>{" "}
                        {r.result}
                      </td>
                      <td>{r.time || "—"}</td>
                    </tr>,
                    open === id && (
                      <tr key={id + ":detail"} className="detail-row">
                        <td colSpan={5}>
                          <Detail path={r.path} />
                        </td>
                      </tr>
                    ),
                  ];
                })}
              </tbody>
            </table>
          </div>
        )}
        {rows.length > shown && (
          <Button variant="secondary" onClick={() => setShown(shown + PAGE)}>
            Show more ({rows.length - shown} left)
          </Button>
        )}
      </Card>
      <Card className="panel" title="House builds" description="Each build run with how long it took and how many blocks went down.">
        {builds === null ? (
          <p>Loading…</p>
        ) : builds.length === 0 ? (
          <div className="empty">No builds yet.</div>
        ) : (
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>When</th>
                  <th>House</th>
                  <th>Seed</th>
                  <th>Result</th>
                  <th>Time</th>
                  <th>Blocks placed</th>
                </tr>
              </thead>
              <tbody>
                {builds.slice(0, PAGE).map((b) => {
                  const r = buildRow(b);
                  return (
                    <tr key={r.run}>
                      <td>{when(r.when)}</td>
                      <td>{r.house}</td>
                      <td>{String(b.seed ?? "—")}</td>
                      <td>{r.result}</td>
                      <td>{r.time || "—"}</td>
                      <td>{r.placed || "—"}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </Card>
          <DesignArena />
          <ConvertSchematic />
        </>
      )}
    </div>
  );
}
