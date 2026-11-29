"""Transactional compressed spatial sections, separate from the motor loop."""

import heapq
import json
import sqlite3
import threading
import time
from collections import defaultdict
from contextlib import contextmanager
from pathlib import Path

from mclab import section_codec
from mclab.section_codec import merge_rows, merge_section, section_key

# Longest a terrain flush holds the write lock before committing.
WRITE_SLICE_S = 0.02


def _box(lo, hi):
    """Section-box filter; x as an IN list so the (namespace,x,z,y) key seeks z.

    `x BETWEEN` turned every lookup into a scan of whole x columns, which grows
    with the world. Ints are formatted by int(), so inlining them is safe.
    """
    xs = ",".join(str(int(v)) for v in range(lo[0], hi[0] + 1))
    return f"namespace=? AND x IN ({xs}) AND z BETWEEN ? AND ? AND y BETWEEN ? AND ?"


class MapArchive:
    """Sparse 16-cube sections; explicit air replaces solids, absent cells stay unknown.

    Schema-one indexed cells migrate transactionally, including all namespaces and
    coverage gaps. A failed migration leaves the original archive usable.
    """

    def __init__(self, path, identity):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.identity = identity
        self._others = 0  # waiting writers the terrain flush yields to
        self._counting = threading.Lock()
        # One connection stays open so the write-ahead log survives between the
        # short-lived ones below: otherwise each close checkpoints and deletes it
        # (run 20261112T043759535110Z: ten opens, 1.75 s standing at spawn).
        self._keep = sqlite3.connect(self.path, check_same_thread=False)
        self._keep.execute("PRAGMA journal_mode=WAL")
        # a read is what opens the log
        self._keep.execute("SELECT count(*) FROM sqlite_master").fetchall()
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            version = db.execute("PRAGMA user_version").fetchone()[0]
            if version not in (0, 1, 2):
                raise ValueError("Unsupported spatial archive schema")
            db.execute("""
                CREATE TABLE IF NOT EXISTS sections (
                    namespace TEXT NOT NULL, x INTEGER NOT NULL,
                    y INTEGER NOT NULL, z INTEGER NOT NULL,
                    payload BLOB NOT NULL,
                    PRIMARY KEY(namespace,x,z,y))
            """)
            db.execute("""
                CREATE TABLE IF NOT EXISTS coverage (
                    namespace TEXT PRIMARY KEY, trusted INTEGER NOT NULL)
            """)
            if version == 1:
                rows = db.execute("SELECT namespace,payload FROM cells")
                while batch := rows.fetchmany(4096):
                    namespaces = defaultdict(list)
                    for namespace, payload in batch:
                        namespaces[namespace].append(json.loads(payload))
                    for namespace, cells in namespaces.items():
                        self._write_cells(db, namespace, cells)
                db.execute("DROP TABLE cells")
            db.execute("PRAGMA user_version=2")

    def close(self):
        """Fold the log into the file. The archive stays usable, only slower."""
        self._keep.close()

    @contextmanager
    def connect(self, writing=False):
        """`writing=True` makes a terrain flush give way; WAL readers never wait."""
        if not writing:
            with self._connect() as db:
                yield db
            return
        with self._counting:
            self._others += 1
        try:
            with self._connect() as db:
                yield db
        finally:
            with self._counting:
                self._others -= 1

    @contextmanager
    def _connect(self):
        db = sqlite3.connect(self.path, timeout=5)
        try:
            db.execute("PRAGMA journal_mode=WAL")
            # NORMAL: no disk sync per commit (190 ms each on the results drive).
            # The file cannot corrupt; a power cut can lose the last commits, which
            # leaves older terrain hints that the next sighting replaces.
            db.execute("PRAGMA synchronous=NORMAL")
            with db:
                yield db
        finally:
            db.close()

    @staticmethod
    def _write_cells(db, namespace, cells):
        sections = defaultdict(dict)
        for cell in cells:
            p = tuple(cell["position"])
            sections[section_key(p)][p] = cell
        for key, changes in sections.items():
            MapArchive._merge(db, namespace, key, merge_section, changes.values())

    @staticmethod
    def _merge(db, namespace, key, merge, changes):
        row = db.execute(
            "SELECT payload FROM sections WHERE namespace=? AND x=? AND y=? AND z=?",
            (namespace, *key),
        ).fetchone()
        db.execute(
            "INSERT INTO sections VALUES(?,?,?,?,?) "
            "ON CONFLICT(namespace,x,z,y) DO UPDATE SET payload=excluded.payload",
            (namespace, *key, merge(row[0] if row else None, changes)),
        )

    def write(self, cells):
        with self.connect() as db:
            # Serialize read/merge/write across independent writer connections.
            db.execute("BEGIN IMMEDIATE")
            self._write_cells(db, self.identity.key, cells)

    def write_deltas(self, deltas):
        """Merge `(key, [(offset, facts, provenance), ...])` in short transactions.

        One transaction for a whole flush held the write lock ~4 s and every place
        graph write waited on it (run 20261112T033833606944Z). Each section is still
        merged atomically; a failure raises and the caller records a gap.
        """
        with self._connect() as db:
            began = None
            for key, rows in deltas:
                if began is None:
                    db.execute("BEGIN IMMEDIATE")
                    began = time.monotonic()
                self._merge(db, self.identity.key, key, merge_rows, rows)
                if time.monotonic() - began > WRITE_SLICE_S:
                    db.commit()
                    began = None
                    # sqlite's busy handler polls up to 100 ms apart and would miss
                    # this gap: hold off while another writer has a connection.
                    # Bounded, so a caller that keeps a connection open cannot
                    # stop terrain being saved.
                    wait_until = time.monotonic() + 0.2
                    while self._others and time.monotonic() < wait_until:
                        time.sleep(0.001)

    def section_keys(self):
        """Keys of every stored section in this namespace (no payload decode)."""
        with self.connect() as db:
            return {
                tuple(row)
                for row in db.execute(
                    "SELECT x,y,z FROM sections WHERE namespace=?", (self.identity.key,)
                )
            }

    def watermark(self):
        """Highest row id now stored: rows at or below it predate this moment.

        An upsert keeps its row id, so a section first stored earlier stays old.
        Never VACUUM these files: it may renumber row ids.
        """
        with self.connect() as db:
            return db.execute("SELECT coalesce(max(rowid),0) FROM sections").fetchone()[
                0
            ]

    def keys_near(self, lo, hi, watermark):
        """`(key, stored_before_watermark)` for section keys in an inclusive box.

        Bounded by the box: one primary-key seek per x section (no table scan).
        """
        with self.connect() as db:
            return [
                ((x, y, z), bool(old))
                for x, y, z, old in db.execute(
                    "SELECT x,y,z,rowid<=? FROM sections WHERE " + _box(lo, hi),
                    (watermark, self.identity.key, lo[2], hi[2], lo[1], hi[1]),
                )
            ]

    def drop_terrain_after_gap(self):
        """An earlier session lost writes, so what it stored may be stale: forget
        that terrain (places stay) and clear the gap. Never clear a gap without
        it. A live session keeps failing closed on its own `SpatialMemory.gap`.
        Returns True when terrain was dropped."""
        key = self.identity.key
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            gap = db.execute(
                "SELECT 1 FROM coverage WHERE namespace=? AND NOT trusted", (key,)
            ).fetchone()
            if gap is None:
                return False
            db.execute("DELETE FROM sections WHERE namespace=?", (key,))
            db.execute("DELETE FROM coverage WHERE namespace=?", (key,))
            return True

    def mark_gap(self):
        with self.connect() as db:
            db.execute(
                "INSERT INTO coverage VALUES(?,0) "
                "ON CONFLICT(namespace) DO UPDATE SET trusted=0",
                (self.identity.key,),
            )

    def recall(self, center, radius, height, *, limit, section_limit=None, only=None):
        """Bound returned cells and decoded working set; disk work is explicit.

        With `only`, sections outside that key set are not decoded.
        """
        if min(radius, height) < 0 or limit < 1:
            raise ValueError("Invalid map recall bounds")
        if section_limit is not None and (
            type(section_limit) is not int or section_limit < 1
        ):
            raise ValueError("Invalid recall section budget")
        x, y, z = center
        lower = (x - radius, y - height, z - radius)
        upper = (x + radius, y + height, z + radius)
        with self.connect() as db:
            gap = db.execute(
                "SELECT trusted FROM coverage WHERE namespace=?", (self.identity.key,)
            ).fetchone()
            if gap is not None and not gap[0]:
                raise RuntimeError("Archive has an observation gap; rescan required")
            lo, hi = section_key(lower), section_key(upper)
            query = "SELECT x,y,z,payload FROM sections WHERE " + _box(lo, hi)
            parameters = [self.identity.key, lo[2], hi[2], lo[1], hi[1]]
            if only is not None:
                # before the LIMIT: wanted sections past the nearest N still count
                if not only:
                    return []
                query += " AND (x,y,z) IN (VALUES " + ",".join(["(?,?,?)"] * len(only))
                query += ")"
                parameters.extend(v for key in only for v in key)
            if section_limit is not None:
                sx, sy, sz = section_key(center)
                query += " ORDER BY (x-?)*(x-?)+(y-?)*(y-?)+(z-?)*(z-?),x,y,z LIMIT ?"
                parameters.extend([sx, sx, sy, sy, sz, sz, section_limit])
            rows = db.execute(query, parameters)

            (lx, ly, lz), (ux, uy, uz) = lower, upper

            def admitted():
                """`(distance, position, facts, provenance)` per cell in the box.
                Records are built for the kept cells only: a section holds 4,096
                and the surroundings recall keeps that many of 32 sections."""
                for sx, sy, sz, payload in rows:
                    if only is not None and (sx, sy, sz) not in only:
                        continue
                    for row in section_codec.section_rows((sx, sy, sz), payload):
                        px, py, pz = row[0]
                        if lx <= px <= ux and ly <= py <= uy and lz <= pz <= uz:
                            distance = (px - x) ** 2 + (py - y) ** 2 + (pz - z) ** 2
                            yield distance, *row

            nearest = heapq.nsmallest(limit, admitted(), key=lambda row: row[:2])
            return [section_codec.build_cell(*row[1:]) for row in nearest]
