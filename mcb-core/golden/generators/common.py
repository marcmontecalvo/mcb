"""Shared helpers for the golden generators (throwaway; the outputs are what matters).

Every generator imports this module first: it puts the repo's src/, tests/ and scripts/
on sys.path, so the REAL Python functions are called, and gives one deterministic JSON
writer (no timestamps, stable key order, gzip with mtime 0).
"""

from __future__ import annotations

import dataclasses
import gzip
import hashlib
import json
import random
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]  # <repo>/mcb-core/golden/generators/common.py
OUT = REPO / "mcb-core" / "golden"
for sub in ("src", "tests", "scripts"):
    p = str(REPO / sub)
    if p not in sys.path:
        sys.path.insert(0, p)

FIXTURES = sorted((REPO / "tests/fixtures/schematics").glob("*.build.json"))
GZIP_OVER = 1_000_000


def fixture_name(path: Path) -> str:
    return path.name.removesuffix(".build.json")


def load_build(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def pos(p) -> list:
    return [int(p[0]), int(p[1]), int(p[2])]


def ser(o):
    """Plain-JSON form: tuples and sets become lists (sets sorted), dataclasses become
    {"type": ClassName, ...fields}, dict keys that are tuples are refused."""
    if o is None or isinstance(o, (bool, int, str)):
        return o
    if isinstance(o, float):
        return o
    if dataclasses.is_dataclass(o) and not isinstance(o, type):
        out = {"type": type(o).__name__}
        for f in dataclasses.fields(o):
            out[f.name] = ser(getattr(o, f.name))
        return out
    if isinstance(o, dict):
        for k in o:
            if not isinstance(k, str):
                raise TypeError(f"non-string dict key {k!r}")
        return {k: ser(v) for k, v in o.items()}
    if isinstance(o, (set, frozenset)):
        return [ser(v) for v in sorted(o, key=_sortkey)]
    if isinstance(o, (list, tuple)):
        return [ser(v) for v in o]
    if hasattr(o, "items"):  # mappingproxy, Counter
        return {k: ser(v) for k, v in o.items()}
    raise TypeError(f"cannot serialise {type(o)}: {o!r}")


def _sortkey(v):
    return json.dumps(ser(v), sort_keys=True)


def _dumps(o, depth: int, level: int = 0) -> str:
    """Readable layout: containers down to ``depth`` levels get one item per line, the
    rest is compact. Deterministic."""
    if (
        level >= depth
        or not isinstance(o, (dict, list))
        or not o
        or (isinstance(o, list) and not any(isinstance(v, (dict, list)) for v in o))
    ):
        return json.dumps(o, separators=(",", ":"), ensure_ascii=False)
    pad = " " * (level + 1)
    if isinstance(o, dict):
        parts = [
            f"{pad}{json.dumps(k, ensure_ascii=False)}:{_dumps(v, depth, level + 1)}"
            for k, v in o.items()
        ]
        return "{\n" + ",\n".join(parts) + "\n" + " " * level + "}"
    parts = [f"{pad}{_dumps(v, depth, level + 1)}" for v in o]
    return "[\n" + ",\n".join(parts) + "\n" + " " * level + "]"


def write(topic: str, name: str, obj, depth: int = 2) -> Path:
    """Write OUT/topic/name.json (gzipped as .json.gz when over 1 MB)."""
    text = _dumps(ser(obj), depth) + "\n"
    data = text.encode("utf-8")
    folder = OUT / topic
    folder.mkdir(parents=True, exist_ok=True)
    for stale in (folder / f"{name}.json", folder / f"{name}.json.gz"):
        if stale.exists():
            stale.unlink()
    if len(data) > GZIP_OVER:
        path = folder / f"{name}.json.gz"
        path.write_bytes(gzip.compress(data, compresslevel=9, mtime=0))
    else:
        path = folder / f"{name}.json"
        path.write_bytes(data)
    return path


def world_cells(world: dict) -> list:
    """A dict world (pos -> state or None) as a sorted [[x,y,z,state|null],...] list."""
    return [[*pos(p), s] for p, s in sorted(world.items())]


def at(world: dict):
    """The world callable the planner takes: unknown (None) outside the dict."""
    return lambda *p: world.get(p)


def sha256(path: Path) -> str:
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def rng(*key) -> random.Random:
    """A Random seeded from a stable string (never from the clock or hash())."""
    digest = hashlib.sha256("|".join(map(str, key)).encode()).digest()
    return random.Random(int.from_bytes(digest[:8], "big"))


def blocks_pack():
    from mclab.companion_jobs import load_vanilla_pack

    return load_vanilla_pack()


FACT_KEYS = ("item", "gravity", "needs_support", "full_cube", "solid")


def facts_for(blocks: dict, idents) -> dict:
    """The block facts the planner reads, for the idents given (sorted)."""
    out = {}
    for ident in sorted(set(idents)):
        f = blocks.get(ident)
        if f is not None:
            out[ident] = {k: f[k] for k in f if k in FACT_KEYS}
    return out


def ident(state: str) -> str:
    return state.partition("[")[0]
