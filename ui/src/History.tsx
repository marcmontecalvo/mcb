// Past results and house builds as tables; a row opens its full summary.
import { useEffect, useState } from "react";
import { Badge, Button, Card } from "@homenet/ui";
import { api } from "./api";
import { buildRow, conversionText, resultRow, type Conversion } from "./forms";
import { type Build, buildChange, MAX_RUNS, type Run } from "./compare";
import { CompareBuild, CompareRuns } from "./ComparePanels";
import { DesignArena } from "./DesignArena";
import { SavedRuns } from "./SavedRuns";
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
        File: <code>{path}</code>{" "}
        <a href={`/api/detail?path=${encodeURIComponent(path)}`} download={path.replaceAll("/", "-")}>
          Download
        </a>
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

export function History() {
  const [view, setView] = useState<"results" | "saved" | "scenarios">("results");
  const [results, setResults] = useState<Rec[] | null>(null);
  const [builds, setBuilds] = useState<Build[] | null>(null);
  const [picked, setPicked] = useState<string[]>([]);
  const [comparing, setComparing] = useState(false);
  const [openBuild, setOpenBuild] = useState("");
  const [error, setError] = useState("");
  const [filter, setFilter] = useState("");
  const [shown, setShown] = useState(PAGE);
  const [open, setOpen] = useState("");
  const load = () => {
    setError("");
    Promise.all([api<Rec[]>("/api/results"), api<Build[]>("/api/builds")]).then(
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
  const idOf = (r: Rec) => String(r.id || r.path);
  const chosen = (results || []).filter((r) => picked.includes(idOf(r)));
  const pick = (id: string) => {
    setPicked(picked.includes(id) ? picked.filter((p) => p !== id) : [...picked, id]);
    setComparing(false);
  };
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
          variant={view === "saved" ? "primary" : "secondary"}
          onClick={() => setView("saved")}
        >
          Saved runs
        </Button>
        <Button
          variant={view === "scenarios" ? "primary" : "secondary"}
          onClick={() => setView("scenarios")}
        >
          Scenarios & comparison
        </Button>
      </div>
      {view === "saved" ? (
        <SavedRuns />
      ) : view === "scenarios" ? (
        <Scenarios />
      ) : (
        <>
          {error && <p className="field-error">{error}</p>}
      <Card className="panel" title="Results" description="Every finished run, newest first. Click a row for its full summary, or tick two to four to compare them.">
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
          <Button
            variant="secondary"
            disabled={chosen.length < 2}
            onClick={() => setComparing(true)}
          >
            Compare{chosen.length ? ` (${chosen.length})` : ""}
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
                  <th aria-label="Compare" />
                  <th>When</th>
                  <th>What</th>
                  <th>Who</th>
                  <th>Outcome</th>
                  <th>Median time</th>
                </tr>
              </thead>
              <tbody>
                {rows.slice(0, shown).map((r) => {
                  const id = idOf(r.raw);
                  return [
                    <tr
                      key={id}
                      className={"clickable" + (open === id ? " open" : "")}
                      tabIndex={0}
                      onClick={() => setOpen(open === id ? "" : id)}
                      onKeyDown={(e) => {
                        if (e.key === "Enter" && e.target === e.currentTarget)
                          setOpen(open === id ? "" : id);
                      }}
                    >
                      <td onClick={(e) => e.stopPropagation()}>
                        <input
                          type="checkbox"
                          aria-label={`Compare ${r.what} of ${when(r.when)}`}
                          checked={picked.includes(id)}
                          disabled={
                            !r.raw.comparison ||
                            (!picked.includes(id) && picked.length >= MAX_RUNS)
                          }
                          onChange={() => pick(id)}
                        />
                      </td>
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
                        <td colSpan={6}>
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
      {comparing && chosen.length > 1 && (
        <CompareRuns
          runs={chosen as Run[]}
          heads={chosen.map((r) => ({
            title: String(r.body || resultRow(r).what),
            note: when(resultRow(r).when),
          }))}
          close={() => setComparing(false)}
        />
      )}
      <Card className="panel" title="House builds" description="Each build run against the run before it of the same house; red got worse by 10% or more. Click a row to compare them.">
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
                  <th>Against the run before</th>
                </tr>
              </thead>
              <tbody>
                {builds.slice(0, PAGE).map((b) => {
                  const r = buildRow(b as unknown as Rec);
                  const change = buildChange(b, builds);
                  const toggle = () => setOpenBuild(openBuild === b.run ? "" : b.run);
                  return [
                    <tr
                      key={r.run}
                      className={"clickable" + (openBuild === b.run ? " open" : "")}
                      tabIndex={0}
                      onClick={toggle}
                      onKeyDown={(e) => {
                        if (e.key === "Enter") toggle();
                      }}
                    >
                      <td>{when(r.when)}</td>
                      <td>{r.house}</td>
                      <td>{String(b.seed ?? "—")}</td>
                      <td>{r.result}</td>
                      <td>{r.time || "—"}</td>
                      <td>{r.placed || "—"}</td>
                      <td className={change.tone || undefined}>{change.text}</td>
                    </tr>,
                    openBuild === b.run && (
                      <tr key={r.run + ":compare"} className="detail-row">
                        <td colSpan={7}>
                          <CompareBuild build={b} builds={builds} />
                        </td>
                      </tr>
                    ),
                  ];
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
