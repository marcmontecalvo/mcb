"""The measured movement tables come from the live recordings and match them."""

import importlib
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
tables = importlib.import_module("movement_tables")


def recording(path, steps, held=None, health=None, heights=None):
    """Moves `steps[i]` blocks along x on tick i, holding forward where `held[i]`."""
    header = {"start": {"x": 0.0, "y": 64.0, "z": 0.0}}
    lines = [json.dumps(header)]
    x = 0.0
    for tick, step in enumerate(steps):
        x += step
        seen = {
            "x": x,
            "y": heights[tick] if heights else 64.0,
            "z": 0.0,
            "health": health[tick] if health else 20.0,
        }
        forward = 1.0 if held and held[tick] else 0.0
        lines.append(
            json.dumps(
                {
                    "tick": tick,
                    "held": {"forward": forward, "strafe": 0.0},
                    "seen": seen,
                }
            )
        )
    path.write_text("\n".join(lines), encoding="utf-8")
    return path


def test_speed_distance_and_the_ticks_to_reach_top_speed(tmp_path):
    row = tables.measure(
        recording(
            tmp_path / "a.jsonl", [0.0, 0.1, 0.17, 0.2, 0.2], held=[0, 1, 1, 1, 1]
        )
    )

    assert row["ticks"] == 5
    assert row["distance"] == 0.67
    assert row["top_speed"] == 4.0
    assert row["to_top"] == 2


def test_stopping_counts_the_ticks_and_distance_after_the_keys_are_released(tmp_path):
    row = tables.measure(
        recording(
            tmp_path / "a.jsonl",
            [0.2, 0.2, 0.1, 0.05, 0.0, 0.0],
            held=[1, 1, 0, 0, 0, 0],
        )
    )

    assert row["stop_ticks"] == 2
    assert row["coast"] == 0.15


def test_a_body_still_moving_when_the_recording_ends_has_no_stopping_figure(tmp_path):
    row = tables.measure(recording(tmp_path / "a.jsonl", [0.2, 0.1], held=[1, 0]))

    assert row["stop_ticks"] is None
    assert row["coast"] is None


def test_a_body_moved_with_no_key_held_has_no_acceleration_or_stopping_figure(tmp_path):
    row = tables.measure(recording(tmp_path / "a.jsonl", [0.3, 0.2]))

    assert row["to_top"] is None
    assert row["stop_ticks"] is None


def test_rise_drop_and_damage_are_measured_from_the_start(tmp_path):
    path = recording(
        tmp_path / "a.jsonl",
        [0.0, 0.0, 0.0],
        heights=[65.25, 60.0, 61.0],
        health=[20.0, 17.5, 18.0],
    )

    row = tables.measure(path)

    assert (row["rise"], row["drop"], row["damage"]) == (1.25, 4.0, 2.5)


def test_every_recording_has_a_named_group():
    names = sorted(path.stem for path in (ROOT / "tests/data/moves").glob("*.jsonl"))

    assert [name for name in names if tables.group(name) is None] == []
    assert tables.group("walk") == "On foot"
    assert tables.group("glide-low-3") == "Elytra and rockets"


def test_the_committed_tables_match_the_recordings():
    text = tables.render(ROOT / "tests/data/moves")

    assert "| walk |" in text
    committed = (ROOT / "docs/MOVEMENT_MEASUREMENTS.md").read_text(encoding="utf-8")
    assert committed == text, "run: uv run --locked python scripts/movement_tables.py"
