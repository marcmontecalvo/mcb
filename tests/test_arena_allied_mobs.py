"""Allied mob groups in arena teams mode: the command line and runs."""

from __future__ import annotations

import importlib.util
import json

import pytest

from mclab import arena_series as ah
from mclab.arena import client as arena
from mclab.paths import ROOT


def test_protocol_is_at_least_6_for_allied_mobs():
    assert arena.PROTOCOL >= 6


def test_parse_team_mobs_cli_helper():
    parsed = arena.parse_team_mobs(
        ["red=skeleton*2+wolf@Fang", "blue=minecraft:zombie*3", "red=witch"]
    )
    assert parsed == {
        "red": [
            {"type": "minecraft:skeleton", "count": 2},
            {"type": "minecraft:wolf", "count": 1, "name": "Fang"},
            {"type": "minecraft:witch", "count": 1},
        ],
        "blue": [{"type": "minecraft:zombie", "count": 3}],
    }
    assert arena.parse_team_mobs(None) is None
    for bad in ("red", "red=", "=zombie", "Red!=zombie", "red=zombie*0"):
        with pytest.raises(arena.ArenaError):
            arena.parse_team_mobs([bad])


def test_arena_hunt_script_cli_accepts_team_mob_and_team_mobs_json(tmp_path):
    spec = importlib.util.spec_from_file_location(
        "arena_hunt_script_allied", ROOT / "scripts/arena-hunt.py"
    )
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    parser = mod._parser()
    args = parser.parse_args(
        [
            "--arena",
            "crossroads",
            "--mode",
            "teams",
            "--team-mob",
            "red=skeleton*2",
            "--team-mob",
            "blue=zombie*3",
        ]
    )
    assert args.team_mob == ["red=skeleton*2", "blue=zombie*3"]

    cfg_path = tmp_path / "mobs.json"
    cfg_path.write_text(
        json.dumps(
            {
                "team_mobs": {
                    "red": [{"type": "minecraft:skeleton", "count": 2}],
                    "blue": [{"type": "minecraft:zombie", "count": 3}],
                },
                "team_mob_kits": {
                    "red": {"give": [{"item": "minecraft:bow", "count": 1}]}
                },
            }
        ),
        encoding="utf-8",
    )
    args_json = parser.parse_args(
        [
            "--arena",
            "crossroads",
            "--mode",
            "teams",
            "--team-mobs-json",
            str(cfg_path),
        ]
    )
    assert args_json.team_mobs_json == str(cfg_path)

    # Rejects --team-mob in non-teams mode
    with pytest.raises(SystemExit) as bad_mode:
        mod.main(
            [
                "--arena",
                "vault",
                "--mode",
                "waves",
                "--wave",
                "zombie*1",
                "--team-mob",
                "red=skeleton*2",
            ]
        )
    assert bad_mode.value.code == 2

    # Rejects combining --team-mob and --team-mobs-json
    with pytest.raises(SystemExit) as both_flags:
        mod.main(
            [
                "--arena",
                "crossroads",
                "--mode",
                "teams",
                "--team-mob",
                "red=skeleton*2",
                "--team-mobs-json",
                str(cfg_path),
            ]
        )
    assert both_flags.value.code == 2


def test_arena_hunt_script_forwards_team_mobs_json_and_team_mob_to_run_series(
    monkeypatch, tmp_path
):
    spec = importlib.util.spec_from_file_location(
        "arena_hunt_script_forward", ROOT / "scripts/arena-hunt.py"
    )
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)

    captured = []

    class DummyClient:
        def require_protocol(self):
            return {"protocol": arena.PROTOCOL}

    def fake_run_series(*args, **kwargs):
        captured.append(kwargs)
        out = tmp_path / "run.json"
        out.write_text(json.dumps({"summary": {"runs": 1}}), encoding="utf-8")
        return out

    monkeypatch.setattr(
        arena.ArenaClient, "from_state", classmethod(lambda cls: DummyClient())
    )
    monkeypatch.setattr(ah, "run_series", fake_run_series)

    # 1) --team-mob (mob-only, no --team required!)
    rc1 = mod.main(
        [
            "--arena",
            "crossroads",
            "--mode",
            "teams",
            "--team-mob",
            "red=skeleton*2",
            "--team-mob",
            "blue=zombie*3",
            "--out",
            str(tmp_path),
        ]
    )
    assert rc1 == 0
    assert captured[-1]["team_mobs"] == {
        "red": [{"type": "minecraft:skeleton", "count": 2}],
        "blue": [{"type": "minecraft:zombie", "count": 3}],
    }
    assert captured[-1]["team_mob_kits"] is None
    assert captured[-1]["teams"] is None

    # 2) --team-mobs-json inline bare dict + wrapped object with kits
    inline = json.dumps(
        {
            "red": [{"type": "minecraft:wolf", "count": 2}],
            "blue": [{"type": "minecraft:blaze", "count": 1}],
        }
    )
    rc2 = mod.main(
        [
            "--arena",
            "crossroads",
            "--mode",
            "teams",
            "--team-mobs-json",
            inline,
            "--out",
            str(tmp_path),
        ]
    )
    assert rc2 == 0
    assert captured[-1]["team_mobs"]["red"][0]["type"] == "minecraft:wolf"

    wrapped_file = tmp_path / "wrapped.json"
    wrapped_file.write_text(
        json.dumps(
            {
                "team_mobs": {
                    "red": [{"type": "minecraft:skeleton", "count": 2}],
                    "blue": [{"type": "minecraft:zombie", "count": 2}],
                },
                "team_mob_kits": {
                    "red": {"give": [{"item": "minecraft:bow", "count": 1}]}
                },
            }
        ),
        encoding="utf-8",
    )
    rc3 = mod.main(
        [
            "--arena",
            "crossroads",
            "--mode",
            "teams",
            "--team-mobs-json",
            str(wrapped_file),
            "--out",
            str(tmp_path),
        ]
    )
    assert rc3 == 0
    assert captured[-1]["team_mob_kits"] == {
        "red": {"give": [{"item": "minecraft:bow", "count": 1}]}
    }

    # Bad JSON shapes rejected with exit code 2
    for bad_json in ("[]", '{"team_mobs": {}, "extra": 1}'):
        with pytest.raises(SystemExit) as bad_err:
            mod.main(
                [
                    "--arena",
                    "crossroads",
                    "--mode",
                    "teams",
                    "--team-mobs-json",
                    bad_json,
                ]
            )
        assert bad_err.value.code == 2
