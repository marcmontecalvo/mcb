// Every run kept on this computer: find one, name it, hold up to four side by side.
import { useEffect, useState } from "react";
import { Badge, Button, Card } from "@homenet/ui";
import { api } from "./api";
import { MAX_RUNS } from "./compare";
import { Table, useShown } from "./ComparePanels";
import {
  clock,
  compareUrl,
  type Listing,
  progress,
  type Saved,
  sameText,
  type SideBySide,
  tone,
} from "./saved";

const PAGE = 40;
const when = (at: string | null) =>
  at ? new Date(at).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" }) : "—";

function NameRun({ run, done }: { run: Saved; done: () => void }) {
  const [name, setName] = useState(run.name ?? "");
  const [note, setNote] = useState(run.note ?? "");
  const [error, setError] = useState("");
  async function save() {
    try {
      await api("/api/runs/mark", "POST", { run: run.run, name, note });
      done();
    } catch (e) {
      setError((e as Error).message);
    }
  }
  return (
    <div className="history-tools">
      <input aria-label="Name" placeholder="Name" value={name} onChange={(e) => setName(e.target.value)} />
      <input aria-label="Note" placeholder="Note" value={note} onChange={(e) => setNote(e.target.value)} />
      <Button variant="secondary" onClick={save}>
        Save
      </Button>
      {error && <p className="field-error">{error}</p>}
    </div>
  );
}

function Comparison({ side, close }: { side: SideBySide; close: () => void }) {
  const top = useShown(side.runs.map((r) => r.run).join());
  return (
    <div ref={top}>
      <Card className="panel" title="Side by side">
        {side.why_not && (
          <p className="warn">
            {side.why_not[0].toUpperCase() + side.why_not.slice(1)}. Nothing is marked better or worse.
          </p>
        )}
        <Table
          heads={side.runs.map((r) => ({ title: r.name || r.label, note: r.short }))}
          sections={side.sections}
        />
        <p>
          {sameText(side)} {side.notes.join(" ")} Changes are against the first run; green and red
          start at 10%.
        </p>
        <Button variant="secondary" onClick={close}>
          Close comparison
        </Button>
      </Card>
    </div>
  );
}

export function SavedRuns() {
  const [listing, setListing] = useState<Listing | null>(null);
  const [words, setWords] = useState("");
  const [last, setLast] = useState(PAGE);
  const [picked, setPicked] = useState<string[]>([]);
  const [naming, setNaming] = useState("");
  const [side, setSide] = useState<SideBySide | null>(null);
  const [error, setError] = useState("");
  const [again, setAgain] = useState(0);
  useEffect(() => {
    let current = true; // an answer to older words must not replace a newer one
    const timer = setTimeout(() => {
      api<Listing>(`/api/runs?last=${last}&find=${encodeURIComponent(words)}`).then(
        (value) => {
          if (!current) return;
          setListing(value);
          setError("");
        },
        (e) => {
          if (current) setError(String(e.message));
        },
      );
    }, 200);
    return () => {
      current = false;
      clearTimeout(timer);
    };
  }, [words, last, again]);
  async function compare() {
    try {
      setSide(await api<SideBySide>(compareUrl(picked)));
      setError("");
    } catch (e) {
      setSide(null);
      setError((e as Error).message);
    }
  }
  const pick = (run: string) =>
    setPicked(picked.includes(run) ? picked.filter((p) => p !== run) : [...picked, run]);
  const runs = listing?.runs ?? [];
  return (
    <>
      <Card
        className="panel"
        title="Saved runs"
        description="Every run made on this computer, also from checkouts that are gone. Tick up to four and compare; one alone is held against the run of the same task before it."
      >
        <div className="history-tools">
          <input
            aria-label="Find runs"
            placeholder="Find, e.g. house-large 3 bots pass"
            value={words}
            onChange={(e) => {
              setWords(e.target.value);
              setLast(PAGE);
            }}
          />
          <Button variant="secondary" onClick={() => setAgain(again + 1)}>
            Refresh
          </Button>
          <Button variant="secondary" disabled={!picked.length} onClick={compare}>
            Compare{picked.length ? ` (${picked.length})` : ""}
          </Button>
          {picked.length > 0 && (
            <Button variant="secondary" onClick={() => setPicked([])}>
              Untick all
            </Button>
          )}
        </div>
        {error && <p className="field-error">{error}</p>}
        {listing?.unreadable.map((line) => (
          <p key={line} className="field-error">
            Could not read {line}
          </p>
        ))}
        {listing === null ? (
          !error && <p>Loading…</p>
        ) : runs.length === 0 ? (
          <div className="empty">{words ? "No run has all of these words." : "No runs yet."}</div>
        ) : (
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th aria-label="Compare" />
                  <th>When</th>
                  <th>What</th>
                  <th>Outcome</th>
                  <th>Time</th>
                  <th>Done</th>
                  <th>Checkout</th>
                  <th>Name</th>
                </tr>
              </thead>
              <tbody>
                {runs.map((r) => (
                  <tr key={r.run}>
                    <td>
                      <input
                        type="checkbox"
                        aria-label={`Compare ${r.short}`}
                        checked={picked.includes(r.run)}
                        disabled={!picked.includes(r.run) && picked.length >= MAX_RUNS}
                        onChange={() => pick(r.run)}
                      />
                    </td>
                    <td title={r.run}>
                      {when(r.started_at)} <small>{r.short}</small>
                    </td>
                    <td>{r.label}</td>
                    <td>
                      <Badge tone={tone(r.outcome)}>{r.outcome}</Badge>
                    </td>
                    <td>{clock(r.duration_s)}</td>
                    <td>{progress(r)}</td>
                    <td>{r.checkout}</td>
                    <td>
                      {naming === r.run ? (
                        <NameRun
                          run={r}
                          done={() => {
                            setNaming("");
                            setAgain(again + 1);
                          }}
                        />
                      ) : (
                        <>
                          {r.name} {r.note && <small>{r.note}</small>}{" "}
                          <button
                            className="link"
                            aria-label={`Name ${r.short}`}
                            onClick={() => setNaming(r.run)}
                          >
                            {r.name || r.note ? "Change" : "Name it"}
                          </button>
                        </>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {listing && listing.total > runs.length && (
          <Button variant="secondary" onClick={() => setLast(last + PAGE)}>
            Show more ({listing.total - runs.length} left)
          </Button>
        )}
      </Card>
      {side && <Comparison side={side} close={() => setSide(null)} />}
    </>
  );
}
