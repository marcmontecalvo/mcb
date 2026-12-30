// The History page's comparisons, drawn from compare.ts.
import { useEffect, useRef, useState } from "react";
import { Button, Card } from "@homenet/ui";
import {
  type Build,
  compareBuilds,
  compareRuns,
  logNote,
  type Row,
  type Run,
  type Section,
  verdict,
} from "./compare";
import { buildRow } from "./forms";

export type Head = { title: string; note?: string };

function Rows({ rows }: { rows: Row[] }) {
  return rows.map((row) => (
    <tr key={row.label}>
      <th scope="row">{row.label}</th>
      {row.cells.map((cell, i) => (
        <td key={i} className={cell.tone || undefined}>
          {cell.text}
          {cell.note && <small>{cell.note}</small>}
        </td>
      ))}
    </tr>
  ));
}

export function Table({ heads, sections }: { heads: Head[]; sections: Section[] }) {
  return (
    <div className="table-wrap">
      <table className="compare">
        <thead>
          <tr>
            <th>Measure</th>
            {heads.map((head, i) => (
              <th key={i}>
                {head.title}
                {head.note && <small>{head.note}</small>}
              </th>
            ))}
          </tr>
        </thead>
        {sections.map((section) => (
          <tbody key={section.title}>
            {section.title && (
              <tr>
                <th className="group" colSpan={heads.length + 1}>
                  {section.title}
                </th>
              </tr>
            )}
            <Rows rows={section.rows} />
          </tbody>
        ))}
      </table>
    </div>
  );
}

/** Brings what was just opened into view. */
export function useShown(key: string) {
  const top = useRef<HTMLDivElement>(null);
  useEffect(() => {
    top.current?.scrollIntoView({ block: "nearest" });
  }, [key]);
  return top;
}

export function CompareRuns({
  runs,
  heads,
  close,
}: {
  runs: Run[];
  heads: Head[];
  close: () => void;
}) {
  const top = useShown(heads.map((h) => h.note).join());
  const { sameTasks, main, attempts, setup } = compareRuns(runs);
  return (
    <div ref={top}>
      <Card className="panel" title="Selected runs">
        {!sameTasks && (
          <p>These runs did different tasks, so their times and totals don't compare directly.</p>
        )}
        <Table heads={heads} sections={main} />
        <details>
          <summary>Each attempt</summary>
          <Table heads={heads} sections={attempts} />
        </details>
        {setup.length > 0 && (
          <details>
            <summary>Recorded setup</summary>
            <Table heads={heads} sections={[{ title: "", rows: setup }]} />
          </details>
        )}
        <p>
          Green is the lower value, marked only when the runs did the same tasks, every attempt
          succeeded and nothing is missing. 2 HP is one heart.
        </p>
        <Button variant="secondary" onClick={close}>
          Close comparison
        </Button>
      </Card>
    </div>
  );
}

const LEVELS = {
  worse: "Worse than the earlier run",
  better: "Better than the earlier run",
  same: "No change of 10% or more in result, time or blocks a minute",
  "": "Not comparable yet",
};

export function CompareBuild({ build, builds }: { build: Build; builds: Build[] }) {
  const [chosen, setChosen] = useState("");
  const top = useShown(build.run);
  const title = (b: Build) => {
    const r = buildRow(b as unknown as Record<string, unknown>);
    const when = r.when?.toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });
    return `${when ?? b.run} · ${r.house}`;
  };
  const earlier = builds.filter((b) => b.run < build.run);
  const base = earlier.find((b) => b.run === (chosen || build.previous));
  const judged = verdict(build.stats, base?.stats);
  const notes = [build, base]
    .filter((b): b is Build => !!b && !!logNote(b.stats))
    .map((b) => `${title(b)}: ${logNote(b.stats)}.`);
  return (
    <div ref={top} className="build-compare">
      <label>
        Compare with{" "}
        <select value={base?.run ?? ""} onChange={(e) => setChosen(e.target.value)}>
          {!base && <option value="">{earlier.length ? "Choose a run" : "No earlier run"}</option>}
          {earlier.map((b) => (
            <option key={b.run} value={b.run}>
              {title(b)}
              {b.run === build.previous ? " (the run before)" : ""}
            </option>
          ))}
        </select>
      </label>
      {build.start && (
        <p>
          Started at {build.start.join(", ")}
          {build.seed == null ? " in the flat lab world" : `, seed ${build.seed}`}.
        </p>
      )}
      {base && base.build !== build.build && <p className="warn">These are different houses.</p>}
      {base && (
        <p className={`verdict ${judged.level}`}>
          <b>{LEVELS[judged.level]}</b>
          {judged.lines.map((line) => (
            <small key={line}>{line}</small>
          ))}
        </p>
      )}
      <Table
        heads={[
          { title: "This run" },
          ...(base ? [{ title: "Earlier run" }, { title: "Change" }] : []),
        ]}
        sections={compareBuilds(build.stats, base?.stats)}
      />
      <p>
        {notes.join(" ")} Times come from the run's log; building starts at the first block that is
        not dirt or a work station. A dash is not recorded, never zero.
      </p>
    </div>
  );
}
