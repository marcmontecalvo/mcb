// Design a new arena layout from a few numbers (POST /api/arenas). Shown next to
// the arena picker so a new design can be chosen straight away, and on History.
import { useEffect, useState } from "react";
import { Button, Card } from "@homenet/ui";
import { api } from "./api";

type DesignOptions = {
  floors: string[];
  walls: string[];
  covers: string[];
  limits: Record<string, [number, number]>;
  defaults: Record<string, string | number>;
};

export function DesignArena({ onCreated }: { onCreated?: (name: string) => void }) {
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
      {label} ({options.limits[key][0]}–{options.limits[key][1]}){" "}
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
      onCreated?.(made.name);
      setNote(`Saved ${made.path} (${made.size.join("×")}). It is in the arena list now.`);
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
          {busy ? "Saving…" : "Create arena"}
        </Button>
      </div>
      {error && <p className="field-error">{error}</p>}
      {note && <p>{note}</p>}
    </Card>
  );
}
