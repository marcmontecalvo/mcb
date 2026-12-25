"""``mcplay arena plan``: the mod's plan (``arena_plan``) drawn as PNG previews.

The plans themselves are built and judged in Java (mcb-core ``core.arena``); these tests
draw the committed ``arenas/<design>.json`` (generated from those designs) the way the CLI
draws what the mod returns.
"""

import json
import struct
import sys
import zlib

import pytest

from mclab import arena_cli, cli
from mclab.arena import client as arena
from mclab.arena import preview

NAMES = arena.DESIGNS


def shipped(name):
    return json.loads((arena.ARENAS / f"{name}.json").read_text(encoding="utf-8"))


def test_every_design_has_its_generated_plan_file():
    on_disk = {p.stem for p in arena.ARENAS.glob("*.json")}
    assert on_disk == set(NAMES)


@pytest.mark.parametrize("name", NAMES)
def test_every_shipped_plan_says_what_it_is(name):
    plan = shipped(name)
    assert plan["name"] == name and plan["description"]


def test_every_team_is_drawn_in_its_own_color():
    assert set(preview.TEAM_COLORS) == set(arena.TEAM_NAMES)
    assert len(set(preview.TEAM_COLORS.values())) == len(arena.TEAM_NAMES)


def read_png(path):
    raw = path.read_bytes()
    assert raw[:8] == b"\x89PNG\r\n\x1a\n"
    pos, idat, size = 8, b"", None
    while pos < len(raw):
        length, kind = struct.unpack(">I4s", raw[pos : pos + 8])
        body = raw[pos + 8 : pos + 8 + length]
        assert struct.unpack(">I", raw[pos + 8 + length : pos + 12 + length])[
            0
        ] == zlib.crc32(kind + body)
        if kind == b"IHDR":
            size = struct.unpack(">II", body[:8])
        if kind == b"IDAT":
            idat += body
        pos += 12 + length
    return size, zlib.decompress(idat)


def test_png_writer_round_trips(tmp_path):
    canvas = preview.Canvas(4, 3, (10, 20, 30))
    canvas.rect(1, 1, 2, 2, (200, 0, 0))
    path = tmp_path / "x.png"
    canvas.save(path)
    (w, h), data = read_png(path)
    assert (w, h) == (4, 3)
    rows = [data[i * (1 + 12) : (i + 1) * (1 + 12)] for i in range(3)]
    assert rows[0][1:4] == bytes((10, 20, 30))
    assert rows[1][1 + 3 : 1 + 6] == bytes((200, 0, 0))


@pytest.mark.parametrize("name", NAMES)
def test_previews_render_nonblank_pngs(tmp_path, name):
    top, side = preview.render(shipped(name), tmp_path)
    assert top.name == f"{name}-top.png" and side.name == f"{name}-side.png"
    for path in (top, side):
        (w, h), data = read_png(path)
        assert w > 100 and h > 50
        assert len(set(data[1::7])) > 5  # more than a flat fill


def test_the_view_resolves_fills_in_order_and_finds_where_a_player_stands():
    plan = {
        "name": "t",
        "size": [3, 5, 3],
        "fills": [
            {"from": [0, 0, 0], "to": [2, 0, 2], "block": "minecraft:stone"},
            {"from": [1, 0, 1], "to": [1, 3, 1], "block": "minecraft:glass"},
            {"from": [1, 1, 1], "to": [1, 1, 1], "block": "minecraft:air"},
        ],
        "markers": {"teams": {"red": {"pads": [[0, 1, 0]], "entry": [0, 1, 1]}}},
    }
    view = preview.view_of(plan)
    assert view.base(1, 0, 1) == "glass" and view.base(1, 1, 1) == "air"
    assert view.base(0, 0, 0) == "stone" and view.base(0, 1, 0) == "air"
    stands = view.standable()
    assert (0, 1, 0) in stands and (
        1,
        1,
        1,
    ) not in stands  # glass is solid, but boxed in
    assert preview.is_glass("tinted_glass_pane") and not preview.is_glass("stone")
    assert preview.is_passable("red_wall_banner") and not preview.is_passable("glass")


def test_block_colours_are_stable_and_distinct():
    assert preview.block_color("glass") != preview.block_color("stone")
    assert preview.block_color("mystery_block") == preview.block_color("mystery_block")


# --- CLI --------------------------------------------------------------------


class FakeMod:
    """What the mod answers to ``arena_plan``."""

    def __init__(self, problems=()):
        self.problems, self.asked = list(problems), []

    def plan(self, design, params=None):
        self.asked.append(design)
        return {"design": design, "plan": shipped(design), "problems": self.problems}


def run(argv, client, capsys):
    code = arena_cli.main(["plan", *argv], client=client)
    return code, capsys.readouterr().out


def test_cli_plan_one_writes_json_and_previews(capsys, tmp_path):
    mod = FakeMod()
    code, out = run(["duel", "--out", str(tmp_path)], mod, capsys)
    assert code == 0 and mod.asked == ["duel"]
    report = json.loads(out)["arenas"][0]
    assert report["name"] == "duel" and report["problems"] == []
    assert json.loads((tmp_path / "duel.json").read_text(encoding="utf-8")) == shipped(
        "duel"
    )
    assert (tmp_path / "previews" / "duel-top.png").exists()
    assert (tmp_path / "previews" / "duel-side.png").exists()


def test_cli_plan_all_and_no_previews(capsys, tmp_path):
    mod = FakeMod()
    code, out = run(["all", "--out", str(tmp_path), "--no-previews"], mod, capsys)
    assert code == 0 and mod.asked == list(NAMES)
    assert [a["name"] for a in json.loads(out)["arenas"]] == list(NAMES)
    assert all((tmp_path / f"{n}.json").exists() for n in NAMES)
    assert not (tmp_path / "previews").exists()


def test_cli_plan_without_out_writes_previews_only(capsys, tmp_path, monkeypatch):
    monkeypatch.setattr(arena_cli, "ROOT", tmp_path)
    code, out = run(["vault"], FakeMod(), capsys)
    assert code == 0 and "plan" not in json.loads(out)["arenas"][0]
    assert (tmp_path / "results" / "arena-previews" / "vault-top.png").exists()
    assert not (tmp_path / "arenas").exists()


def test_cli_reports_the_validators_problems_and_writes_nothing(capsys, tmp_path):
    mod = FakeMod(["team: 'pink' is not one of red, blue, green, yellow"])
    code, out = run(["duel", "--out", str(tmp_path), "--no-previews"], mod, capsys)
    assert code == 1
    assert json.loads(out)["arenas"][0]["problems"]
    assert not (tmp_path / "duel.json").exists()


def test_cli_rejects_unknown_arena(capsys, tmp_path):
    mod = FakeMod()
    code, out = run(["nope", "--out", str(tmp_path)], mod, capsys)
    assert code == 1 and mod.asked == []
    assert json.loads(out)["reason"] == "unknown_arena"


def test_mcplay_arena_plan_goes_through_the_mod(monkeypatch, capsys, tmp_path):
    mod = FakeMod()
    monkeypatch.setattr(arena.ArenaClient, "from_state", classmethod(lambda c: mod))
    monkeypatch.setattr(
        sys, "argv", ["mcplay", "arena", "plan", "hall", "--out", str(tmp_path)]
    )
    assert cli.main() == 0 and mod.asked == ["hall"]
    assert json.loads(capsys.readouterr().out)["arenas"][0]["name"] == "hall"
