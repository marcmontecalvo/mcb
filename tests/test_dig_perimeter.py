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


def lanes(digger, west: int, east: int, way: int = 1):
    """Stone up to y 50, and in its uppermost layer water from ``west`` to ``east``."""
    rows = {}
    for y in range(-59, TOP):
        for z in range(-1, WIDE + 1):
            row = bytearray(LONG + 2)
            if y <= 50 and 0 <= z < WIDE:
                row[1:-1] = bytes([1]) * LONG
                if y == 50:
                    row[1 + west : 1 + east] = bytes([digger.SOURCE]) * (east - west)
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
    for *_, wide, far, dig, dam in lanes(digger, 10, 18):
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
