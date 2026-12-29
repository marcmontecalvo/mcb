"""The scripted meddler of a live build: what it breaks and when it stops."""

import pytest

from mclab.build_disturb import COBBLE, Disturber
from mclab.build_plan import Template

PLANKS, LANTERN = "minecraft:oak_planks", "minecraft:lantern[hanging=false]"
RUNNING = {"phase": "structure", "done": 10, "total": 100}


def template():
    cells = {(x, 70, z): PLANKS for x in range(8) for z in range(8)}
    cells |= {(x, 71, z): "minecraft:air" for x in range(8) for z in range(8)}
    cells[(3, 71, 3)] = LANTERN
    return Template(cells, (8, 2, 8), (0, 70, 0))


class World:
    def __init__(self, cells):
        self.cells = {c: s.split("[")[0] for c, s in cells.items()}
        self.placed = []

    def __call__(self, at, *, place=(), probe=()):
        def cell(offset):
            return tuple(a + d for a, d in zip(at, offset, strict=True))

        for entry in place:
            self.cells[cell(entry["offset"])] = entry["state"]
            self.placed.append((cell(entry["offset"]), entry["state"]))
        return {"probed": [self.cells[cell(o)] for o in probe]}


def meddler(world, *, seed=1, bodies=(), **options):
    clock = iter(range(0, 100_000, 5))
    return Disturber(
        template(),
        seed,
        world,
        lambda: list(bodies),
        clock=lambda: next(clock),
        **options,
    )


def test_it_breaks_and_misplaces_until_its_edits_are_used_up():
    world = World(template().cells)
    m = meddler(world, edits=9, every=10)
    for _ in range(200):
        m(RUNNING)
    assert len(m.log) == len(world.placed) == 9
    assert {row["kind"] for row in m.log} == {"broken", "wrong", "in the way"}
    assert {s for _, s in world.placed} == {"minecraft:air", COBBLE}


def test_only_a_block_the_chests_have_a_spare_of_is_taken_away():
    world = World(template().cells)
    m = meddler(world, edits=60, every=1)
    for _ in range(300):
        m(RUNNING)
    assert m.spare() == {PLANKS: 60}
    assert (3, 71, 3) not in {c for c, _ in world.placed}


def test_the_same_seed_meddles_the_same():
    logs = []
    for _ in range(2):
        m = meddler(World(template().cells), seed=7, edits=5, every=1)
        for _ in range(50):
            m(RUNNING)
        logs.append(m.log)
    assert logs[0] == logs[1]


@pytest.mark.parametrize(
    "state",
    [{"phase": "site", "done": 1, "total": 100}, {**RUNNING, "done": 95}, {}],
)
def test_it_leaves_site_prep_and_the_last_blocks_alone(state):
    world = World(template().cells)
    m = meddler(world, every=1)
    for _ in range(50):
        m(state)
    assert world.placed == []


def test_nothing_is_put_where_a_body_is():
    world = World(template().cells)
    m = meddler(world, edits=60, every=1, bodies=[[2.5, 71.0, 2.5]])
    for _ in range(300):
        m(RUNNING)
    assert m.log
    assert all(max(abs(c[0] - 2), abs(c[2] - 2)) > 2 for c, _ in world.placed)


def test_a_block_that_is_not_there_yet_is_not_broken():
    empty = dict.fromkeys(template().cells, "minecraft:air")
    m = meddler(World(empty), edits=60, every=1)
    for _ in range(300):
        m(RUNNING)
    assert m.log
    assert "broken" not in {row["kind"] for row in m.log}
