"""Where the wipers of the world eater start, on small drawn lakes."""

import importlib.util
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

SCRIPTS = Path(__file__).parents[1] / "scripts"
WIDE, LONG, TOP = 26, 40, 60


@pytest.fixture(scope="module")
def digger():
    sys.path.insert(0, str(SCRIPTS))
    try:
        spec = importlib.util.spec_from_file_location(
            "dig_perimeter", SCRIPTS / "dig-perimeter.py"
        )
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        yield module
    finally:
        sys.path.remove(str(SCRIPTS))


def lanes(digger, west: int, east: int, way: int = 1, puddle: int = 0):
    """Stone up to y 50, and in its uppermost layer water from ``west`` to ``east``.

    So many springs lie in a hollow of their own a layer higher, at the western end.
    """
    rows = {}
    for y in range(-59, TOP):
        for z in range(-1, WIDE + 1):
            row = bytearray(LONG + 2)
            if y <= 50 and 0 <= z < WIDE:
                row[1:-1] = bytes([1]) * LONG
                if y == 50:
                    row[1 + west : 1 + east] = bytes([digger.SOURCE]) * (east - west)
            if y == 51 and 0 <= z < WIDE:
                row[3 : 3 + puddle] = bytes([digger.SOURCE]) * puddle
            rows[y, z] = bytes(row)
    box = SimpleNamespace(rows=rows, x0=-1, x1=LONG + 1, high=TOP)
    dig = object.__new__(digger.Dig)
    dig.a, dig.north, dig.top = SimpleNamespace(wide=WIDE), 0, [0, 0, 0, 0, 55]
    dig.world = lambda *a, **k: box
    return digger.Dig.wet_lanes(dig, way)


def test_a_lake_is_covered_whole_from_the_bank(digger):
    out = lanes(digger, 5, 35)
    assert sum(one[3] for one in out) == WIDE
    assert {one[0] for one in out} == {3}  # the engine; the bar is two blocks on
    # one block goes under the engine; stones stand behind the bar's front half
    assert all(len(one[5]) == 1 for one in out)
    assert all(at[0] == 5 for one in out for at in one[6])


def test_from_the_other_side_they_start_on_the_other_bank(digger):
    assert {one[0] for one in lanes(digger, 5, 35, way=-1)} == {36}


def test_at_the_wall_the_springs_behind_the_bar_get_stones(digger):
    out = lanes(digger, 0, LONG)
    assert {one[0] for one in out} == {0}
    assert sum(len(one[6]) for one in out) == WIDE
    assert not any(one[5] for one in out)


def test_a_pool_that_costs_more_than_it_has_is_left(digger):
    assert lanes(digger, 10, 12) == []


def test_a_wiper_takes_more_springs_than_it_costs_blocks(digger):
    for *_, wide, far, dig, dam, _ in lanes(digger, 10, 18):
        assert len(dig) + len(dam) < far * wide


def test_springs_that_touch_are_one_pool(digger):
    rows = {(y, z): bytearray(8) for y in (0, 1) for z in range(4)}
    for y, z, x in ((0, 0, 1), (0, 0, 2), (0, 1, 2), (1, 1, 2), (0, 3, 2), (1, 0, 6)):
        rows[y, z][x] = digger.SOURCE
    sizes = sorted(sum(b - a for _, a, b in pool) for pool in digger.pools(rows))
    assert sizes == [1, 1, 4]


def test_a_spring_runs_when_something_beside_it_flows(digger):
    rows = {(y, z): bytearray(6) for y in (0, 1) for z in range(3)}
    rows[1, 1][2] = digger.SOURCE
    assert not digger.Dig.runs(rows, (1, 1), 2, 3)
    rows[0, 1][2] = digger.FLOWING
    assert digger.Dig.runs(rows, (1, 1), 2, 3)


def test_what_is_left_of_a_layer_is_scooped_though_a_lake_lies_in_the_same_row(digger):
    row, over = bytearray(60), bytearray(60)
    for x in (1, 2, 3, 57, 59, *range(10, 40)):
        row[x] = digger.SOURCE
    over[57] = digger.SOURCE
    assert digger.leftovers(bytes(row), bytes(over)) == [1, 2, 3, 59]


def test_wipers_start_behind_a_puddle_that_lies_a_layer_higher(digger):
    out = lanes(digger, 2, 38, puddle=6)
    assert {one[1] for one in out} == {50, 51}
    # the puddle ends at 7, and its own wiper is stopped right behind it
    assert {one[7] for one in out if one[1] == 51} == {11}
    assert all(one[0] > 11 for one in out if one[1] == 50)


def test_wipers_side_by_side_do_not_stick_to_each_other(digger):
    eater = digger.eater
    kinds = eater.in_turn([(0, 5, 0, 8), (9, 5, 8, 4), (0, 5, 12, 8), (0, 9, 8, 8)])
    assert kinds[0] != kinds[1] != kinds[2]
    assert set(kinds) == {eater.SLIME, eater.HONEY}


def test_a_narrow_wiper_waits_when_one_beside_it_would_pass(digger):
    wide, passed = ((0, 5, 0, 8), 0, 90), ((9, 5, 8, 2), 9, 20)
    level, far = ((0, 5, 8, 2), 0, 20), ((99, 5, 8, 2), 99, 120)
    assert digger.apart([passed, wide]) == [wide[0]]
    assert set(digger.apart([level, far, wide])) == {wide[0], level[0], far[0]}


def test_a_mound_holds_up_only_the_lanes_near_it(digger):
    from region_blocks import Box

    box = object.__new__(Box)
    box.x0, box.x1, box.z0, box.z1, box.low, box.high = 0, 100, 0, 98, -64, 80
    box.rows = {
        (y, z): bytes([1]) * 100 if y < (40 if z > 70 else 0) else bytes(100)
        for y in range(-64, 80)
        for z in range(98)
    }
    dig = object.__new__(digger.Dig)
    dig.a, dig.box, dig.lanes = SimpleNamespace(wide=98, long=100), box, 16
    dig.north, dig.south = 0, 98
    out = dig.levels(0)
    assert out[0] == digger.CLEARANCE - 1
    assert out[-1] == 39 + digger.CLEARANCE
    assert out == sorted(out)


def test_no_strip_keeps_the_one_beside_it_from_higher_water(digger):
    rows = {(y, z): bytearray(42) for y in range(-59, 60) for z in range(-1, 27)}
    for (y, z), row in rows.items():
        if 0 <= z < 26 and y <= 49:
            row[1:41] = bytes([digger.SOURCE if y == 49 else 1]) * 40
        if 9 <= z < 17 and y == 50:  # over the middle strip only
            row[5:35] = bytes([digger.SOURCE]) * 30
    box = SimpleNamespace(
        rows={at: bytes(row) for at, row in rows.items()}, x0=-1, x1=41, high=60
    )
    dig = object.__new__(digger.Dig)
    dig.a, dig.north, dig.top = SimpleNamespace(wide=26), 0, [0, 0, 0, 0, 55]
    dig.world = lambda *a, **k: box
    assert max(one[1] for one in dig.wet_lanes(1)) == 50


def test_no_lane_flies_over_a_strip_that_is_done(digger):
    from region_blocks import Box

    box = object.__new__(Box)
    box.x0, box.x1, box.z0, box.z1, box.low, box.high = 0, 100, 0, 98, -64, 80
    box.rows = {
        (y, z): bytes([1]) * 100 if y < (0 if z > 70 else -59) else bytes(100)
        for y in range(-64, 80)
        for z in range(98)
    }
    dig = object.__new__(digger.Dig)
    dig.a, dig.box, dig.lanes = SimpleNamespace(wide=98, long=100), box, 16
    dig.north, dig.south = 0, 98
    out = dig.levels(0)
    assert out[0] is None
    assert out[-1] == digger.CLEARANCE - 1
