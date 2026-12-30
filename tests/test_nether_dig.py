"""The world eater in the Nether: a ceiling, lava in place of water, and debris."""

import importlib.util
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

SCRIPTS = Path(__file__).parents[1] / "scripts"


def load(name: str):
    sys.path.insert(0, str(SCRIPTS))
    try:
        spec = importlib.util.spec_from_file_location(
            name.replace("-", "_"), SCRIPTS / f"{name}.py"
        )
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module
    finally:
        sys.path.remove(str(SCRIPTS))


@pytest.fixture(scope="module")
def digger():
    return load("dig-perimeter")


@pytest.fixture(scope="module")
def sites():
    return load("nether-site")


class Server:
    """Takes down the commands."""

    def __init__(self, within=None):
        self.within, self.said = within, []

    def __call__(self, command):
        self.said.append(command)
        return ""


LONG, WIDE = 40, 26


def nether(digger, deck=60, ground=30, long=LONG, wide=WIDE, more=6):
    """A dig in netherrack up to ``ground``, with a ceiling from y 90 up."""
    d = object.__new__(digger.Dig)
    d.a = SimpleNamespace(long=long, wide=wide, no_moat=False, no_plug=False, small=100)
    d.where, d.deck, d.rcon = digger.NETHER, deck, Server(digger.NETHER.dimension)
    d.sky, d.brim = digger.limits(d.where, deck)
    d.west, d.north, d.east, d.south = 0, 0, long, wide
    d.lanes, d.moves, d.heights, d.cleared, d.dug, d.mended = 4, 0, [], 0, 0, 0
    d.bailed = 0
    d.rows, d.taken, d.saved, d.length = {}, set(), set(), long - 8
    for y in range(128):
        kind = digger.AIR
        if y < 5 or y > 122:
            kind = digger.BEDROCK
        elif y <= ground or y >= 90:
            kind = 1
        for z in range(-more, wide + more):
            d.rows[y, z] = bytearray([kind]) * (long + 2 * more)

    def world(low, high, more_=0):
        from region_blocks import Box

        box = object.__new__(Box)
        box.x0, box.x1, box.z0, box.z1 = -more_, long + more_, -more_, wide + more_
        box.low, box.high = low, high
        box.rows = {
            (y, z): bytes(d.rows[y, z][more - more_ : more + long + more_])
            for y in range(low, high)
            for z in range(box.z0, box.z1)
        }
        return box

    d.world = lambda low, high, more=0: world(low, high, more)
    d.box = d.world(d.where.base, d.sky)
    d.played = {}
    digger.eater.play, d.real_play = (
        lambda rcon, **functions: d.played.update(functions),
        digger.eater.play,
    )
    d.fly = lambda ticks: None
    return d


@pytest.fixture
def dig(digger, tmp_path, monkeypatch):
    monkeypatch.setattr(digger, "SERVER", tmp_path)
    d = nether(digger)
    yield d
    digger.eater.play = d.real_play


def test_the_ceiling_does_not_lift_the_deck(digger, dig):
    assert dig.sky <= 90
    assert set(dig.levels(0)) == {30 + digger.CLEARANCE}


def test_no_lane_flies_higher_than_there_is_room(digger):
    d = nether(digger, deck=60, ground=50)
    digger.eater.play = d.real_play
    assert set(d.levels(0)) == {60}


def test_room_under_the_first_deck_is_dug_by_hand(digger):
    d = nether(digger, deck=60, ground=39)
    blocks = d.headroom()
    lines = d.played["headroom"]
    digger.eater.play = d.real_play
    low = 60 - digger.CLEARANCE + 1
    assert blocks == (39 - low + 1) * LONG * WIDE
    assert f"fill 0 {low} 0 39 {low} 0 minecraft:air" in lines
    assert not any(" 34 " in one.split("minecraft")[0] for one in lines)


def test_lava_falls_down_the_line_and_the_line_stays_under_the_deck(digger, dig):
    dig.rows[45, -1][:] = bytes([1]) * len(dig.rows[45, -1])  # a ledge
    for y in range(31, 90):  # a pillar behind the line, up to the ceiling
        dig.rows[y, -2][10] = dig.rows[y, -1][10] = 1
    assert dig.moat() > 0
    springs = dig.played["springs"]
    assert springs and all(one.endswith("minecraft:lava") for one in springs)
    heights = [int(one.split()[2]) for one in springs]
    assert min(heights) == 30 and max(heights) == dig.brim - 1 < 60 - 6
    assert "fill 0 5 -1 0 45 -1 minecraft:air" in dig.played["moat"]
    assert "setblock 0 0 -1 minecraft:air" not in dig.played["moat"]  # bedrock


def test_the_lava_is_turned_off_where_it_was_turned_on(dig):
    dig.moat()
    dig.dry_up()
    on, off = dig.played["springs"], dig.played["dry"]
    stopped = [one for one in off if one.startswith("setblock")]
    assert stopped == [one.replace("lava", "netherrack") for one in on]


def test_the_springs_of_the_line_get_no_stones(digger, dig):
    for (y, z), row in dig.rows.items():  # the line is open
        if y >= 5 and -1 <= z <= WIDE:
            row[5] = row[6 + LONG] = digger.AIR
            if z in (-1, WIDE):
                row[5 : 7 + LONG] = bytes(LONG + 2)
    for y in range(5, 30):
        dig.rows[y, -1][5 : 7 + LONG] = bytes([digger.FLOWING]) * (LONG + 2)
    dig.rows[30, -2][:] = bytes([digger.LAVA]) * len(dig.rows[30, -2])
    dig.rows[20, -1][20] = 1  # gravel in the line
    dig.rows[95, -1][20] = 1  # the ceiling over it
    dig.mend()
    assert dig.played["mend"] == ["setblock 14 20 -1 minecraft:air"]


def test_lava_that_got_in_is_taken_out_as_lava(digger, dig):
    dig.rows[20, 0][15] = digger.FLOWING
    dig.box = dig.world(0, dig.sky)
    dig.mend()
    assert any("replace minecraft:lava[level=" in one for one in dig.played["mend"])
    assert not any("water" in one for one in dig.played["mend"])


def test_debris_that_a_player_sees(digger, dig):
    from region_blocks import DEBRIS

    dig.rows[20, 5][6 + 10] = DEBRIS  # in the rock
    dig.rows[12, 5][6 + 11] = DEBRIS
    dig.rows[12, 5][6 + 12] = digger.AIR
    dig.rows[60, 9][6 + 3] = DEBRIS  # hangs in the air
    rows = dig.world(5, 80).rows
    assert digger.bare(rows, 0) == [(3, 60, 9), (11, 12, 5)]


def test_a_deck_of_another_dimension_closes_its_lanes_there(digger):
    kept, eater = {}, digger.eater
    real, eater.play = eater.play, lambda rcon, **functions: kept.update(functions)
    try:
        eater.put_up(Server("minecraft:the_nether"), 0, [60], 0, 24)
        there = kept["close"][1:]
        eater.put_up(Server(), 0, [60], 0, 24)
        here = kept["close"][1:]
    finally:
        eater.play = real
    # what is scheduled runs in the overworld
    assert there == [f"execute in minecraft:the_nether run {one}" for one in here]


def test_rcon_says_where(monkeypatch):
    rcon = load("rcon")
    one = object.__new__(rcon.Rcon)
    sent = []
    one._send = lambda kind, text: sent.append(text)
    one._receive = lambda: (0, "")
    one.within = "minecraft:the_nether"
    one("function a:b")
    one.within = None
    one("reload")
    assert sent == ["execute in minecraft:the_nether run function a:b", "reload"]


def field(digger, lava_to=0, ledge=()):
    """64 by 64 of netherrack up to y 34, a ceiling from y 85, lava in the west."""
    from region_blocks import LAVA

    rows = {}
    for y in range(5, 110):
        for z in range(64):
            row = bytearray([1 if y <= 34 or y >= 85 else 0]) * 64
            if 10 <= y <= 31:
                row[:lava_to] = bytes([LAVA]) * lava_to
            if y == 50:
                for x in ledge:
                    row[x] = 1
            rows[y, z] = bytes(row)
    return SimpleNamespace(rows=rows, x0=0, z0=0, x1=64, z1=64, low=5, high=110)


def test_a_site_is_dry_and_open(digger, sites):
    best = sites.sites(field(digger, lava_to=32), long=24, wide=26)[0]
    assert best.x >= 32 and best.lava == 0
    assert best.by_hand == 0
    assert best.deck == 34 + digger.CLEARANCE


def test_a_site_has_little_to_dig_by_hand(digger, sites):
    found = sites.sites(field(digger, ledge=range(40, 64)), long=24, wide=26)
    assert found[0].by_hand == 0 and found[0].x + 24 <= 40


def test_sites_do_not_overlap(digger, sites):
    found = sites.sites(field(digger), long=24, wide=26)
    assert len(found) >= 4
    for i, a in enumerate(found):
        for b in found[:i]:
            assert abs(a.x - b.x) >= 24 or abs(a.z - b.z) >= 26


def test_a_site_needs_room_under_the_ceiling(digger, sites):
    low = field(digger)
    low.rows = {
        at: bytes([1]) * 64 if at[0] >= 40 else row for at, row in low.rows.items()
    }
    assert all(one.by_hand > 0 for one in sites.sites(low, long=24, wide=26))


def test_no_lane_flies_where_the_debris_lies(digger):
    """TNT gets down to the floor from higher up as well, and room for a machine is
    dug by hand, debris and all."""
    d = nether(digger, deck=80, ground=12)
    digger.eater.play = d.real_play
    assert set(d.levels(0)) == {digger.NETHER.lowest}
    assert digger.NETHER.lowest - 2 > 24
    assert digger.NETHER.lowest - digger.NETHER.floor < digger.FALL


def test_lava_that_would_run_in_is_walled_off(digger, dig):
    """What fed the line from outside runs on when its own springs are stopped."""
    dig.moat()
    dig.rows[20, -2][6 + 10] = digger.LAVA  # right behind the line
    dig.rows[21, 7][6 - 2] = digger.FLOWING
    dig.rows[20, -3][6 + 30] = digger.LAVA  # behind rock
    dig.rows[8, 12][6 + 12] = digger.FLOWING  # what is left in the hole
    dig.dry_up()
    dry = dig.played["dry"]
    assert "setblock 10 20 -2 minecraft:netherrack" in dry
    assert "setblock -2 21 7 minecraft:netherrack" in dry
    assert "setblock 30 20 -3 minecraft:netherrack" not in dry
    drained = [one for one in dry if one.startswith("fill")]
    assert drained and all("replace minecraft:lava[level=" in one for one in drained)


def test_no_site_is_looked_for_that_the_eater_cannot_dig(sites, monkeypatch, capsys):
    monkeypatch.setattr(sites, "Rcon", lambda **_: pytest.fail("it asked the server"))
    for size in (["--long", "48", "--wide", "34"], ["--long", "16", "--wide", "32"]):
        monkeypatch.setattr(sys, "argv", ["nether-site.py", "0", "0", *size])
        with pytest.raises(SystemExit):
            sites.main()
        assert "multiple of six" in capsys.readouterr().err


def test_debris_in_the_way_of_the_machines_is_written_down(digger, dig):
    from region_blocks import DEBRIS

    dig.rows[dig.deck, 9][6 + 9] = DEBRIS
    dig.headroom()
    assert dig.taken == {(9, dig.deck, 9)}
    dig.taken.clear()
    dig.rows[dig.deck, 9][6 + 9] = digger.AIR
    dig.rows[45, 5][6 + 20] = DEBRIS  # hangs where a lane flies
    dig.rows[40, 9][6 + 1] = DEBRIS  # at the wall
    dig.rows[33, 9][6 + 20] = (
        DEBRIS  # under the lanes, only in the way of a shifted deck
    )
    dig.rows[12, 9][6 + 20] = DEBRIS
    dig.box, dig.heights, dig.first = dig.world(0, dig.sky), [45] * 4, 2
    dig.room(0)
    assert sorted(dig.taken) == [(1, 40, 9), (20, 45, 5)]
    dig.room(1)
    assert sorted(dig.taken) == [(1, 40, 9), (20, 33, 9), (20, 45, 5)]


@pytest.fixture
def low(digger):
    """The last layers: the ground is down at y 10, and lanes fly as low as they may."""
    d = nether(digger, deck=90, ground=10)
    d.box = d.world(0, d.sky)
    d.box.rows = {  # without the ceiling, which is gone by then
        (y, z): bytearray(row if y < 90 else len(row))
        for (y, z), row in d.box.rows.items()
    }
    yield d
    digger.eater.play = d.real_play


def taken(dig, shift):
    dig.taken, dig.shift, dig.first = set(), shift, dig.north + 2 + 3 * shift
    dig.heights = dig.levels(shift)
    dig.room(shift)
    return dig.taken


def test_a_lane_flies_over_debris_that_hangs_in_its_way(digger, low):
    from region_blocks import DEBRIS

    assert set(low.levels(0)) == {45}
    low.box.rows[43, 9][20] = DEBRIS
    assert low.levels(0) == [45, 47, 45, 45]
    assert not taken(low, 0)
    low.box.rows[43, 9][20] = digger.AIR
    low.box.rows[43, 9][1] = DEBRIS  # at the wall more is dug
    assert low.levels(0) == [45, 52, 45, 45]
    assert not taken(low, 0)


def test_a_shifted_deck_flies_higher_over_it(digger, low):
    from region_blocks import DEBRIS

    low.box.rows[35, 12][20] = DEBRIS
    assert low.levels(1) == [45, 53, 45]
    assert not taken(low, 1)
    digger.eater.put_up, real = lambda *a: None, digger.eater.put_up
    low.moves = 3  # the next deck is a shifted one
    low.raise_deck()
    digger.eater.put_up = real
    assert low.saved == {(20, 35, 12)}


def test_debris_too_high_to_fly_over_is_taken_and_written_down(digger, low):
    from region_blocks import DEBRIS

    low.box.rows[44, 12][20] = DEBRIS
    assert low.levels(1) == [45, 62, 45]
    low.box.rows[60, 12][20] = DEBRIS  # TNT from over that would not get down
    assert low.levels(1) == [45, 45, 45]
    assert taken(low, 1) == {(20, 44, 12)}


def test_headroom_leaves_debris_that_is_out_of_the_way(digger):
    from region_blocks import DEBRIS

    d = nether(digger, deck=60, ground=39)
    d.rows[37, 5][6 + 20] = d.rows[53, 5][6 + 20] = DEBRIS
    d.headroom()
    lines = d.played["headroom"]
    digger.eater.play = d.real_play
    assert "fill 0 37 5 19 37 5 minecraft:air" in lines
    assert "fill 21 37 5 39 37 5 minecraft:air" in lines
    assert d.taken == {(20, 53, 5)}


def test_the_line_goes_through_an_older_hole(digger, dig):
    """Beside one there is nothing left over the bedrock."""
    for y in range(1, 90):
        for z in (-2, -1):
            dig.rows[y, z][6 + 10] = digger.AIR
    assert dig.moat() > 0
    assert "setblock 10 1 -2 minecraft:lava" not in dig.played["springs"]
    assert "setblock 10 0 -2 minecraft:lava" not in dig.played["springs"]


def test_lava_that_no_wiper_gets_at_is_bailed_out(digger, dig):
    dig.rows[9, 3][6 + 30] = digger.LAVA
    dig.rows[4, 0][6 + 39] = digger.LAVA
    dig.rows[9, 4][6 + 30] = digger.FLOWING  # runs off by itself
    dig.rows[9, -1][6 + 30] = digger.LAVA  # the line
    assert dig.bail() == 2
    assert sorted(dig.played["bail"]) == [
        "setblock 30 9 3 minecraft:air",
        "setblock 39 4 0 minecraft:air",
    ]


def test_the_rock_under_it_is_dug_then(digger, dig):
    """TNT does nothing in a corner full of lava, so the dig goes on after that."""
    dig.a = SimpleNamespace(**vars(dig.a), minutes=1, resume=True, nether=True, ticks=9)
    dig.a.wet, dig.a.slow, dig.a.least, dig.a.lost = 0.05, 3.5, 0.5, 4
    dig.seen, dig.area, dig.lost = {"solid": 100, "flowing": 0}, LONG * WIDE, 0
    dig.rows[9, 3][6 + 30] = digger.LAVA
    told, springs = [], [1, 0]
    dig.tell = lambda did, **more: told.append(did)
    dig.look = lambda: None
    dig.wall, dig.headroom, dig.plug, dig.wipe = set, int, int, int
    dig.mend, dig.carts = int, lambda: 8
    dig.levels = lambda shift: [60] * 4
    dig.flying = lambda: dig.heights
    dig.raise_deck = lambda: setattr(dig, "heights", [60] * 4)
    dig.lower_deck = lambda: setattr(dig, "heights", [])
    dig.shift = 0
    dig.bail = lambda: springs.pop(0)
    assert dig.dig() == "nothing more to be had"
    assert told.count("bailed") == 1 and not springs
    assert told.index("bailed") < len(told) - 2 and told[-1] == "tnt"
