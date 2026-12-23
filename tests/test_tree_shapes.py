"""Which trees of a schematic a survival build grows (mclab.tree_shapes)."""

import pytest

from mclab.tree_shapes import find_trees

SIZE = (11, 12, 11)
LEAVES, LOG = "minecraft:{}_leaves", "minecraft:{}_log"


def tree(kind="oak", height=5, x=5, z=5):
    """A tree as the game grows it, on one block of dirt."""
    cells = {(x, 0, z): "minecraft:dirt"}
    for up in range(height - 3, height + 1):
        reach = 2 if up < height - 1 else 1
        for dx in range(-reach, reach + 1):
            for dz in range(-reach, reach + 1):
                cells[(x + dx, 1 + up, z + dz)] = LEAVES.format(kind)
    for up in range(height):
        cells[(x, 1 + up, z)] = LOG.format(kind)
    return cells


def found(cells, size=SIZE):
    def at(x, y, z):
        if not (0 <= x < size[0] and 0 <= y < size[1] and 0 <= z < size[2]):
            return None
        return cells.get((x, y, z), "minecraft:air")

    starts = sorted(
        (c for c, s in cells.items() if s.endswith("_log")), key=lambda c: c[1]
    )
    return find_trees(size, at, starts)


def index(x, y, z):
    return (y * SIZE[2] + z) * SIZE[0] + x


@pytest.mark.parametrize(
    ("kind", "height"), [("oak", 4), ("oak", 6), ("birch", 7), ("jungle", 9)]
)
def test_a_tree_as_the_game_grows_it(kind, height):
    cells = tree(kind, height)
    (one,) = found(cells)
    assert (one["cell"], one["kind"]) == (index(5, 1, 5), kind)
    rest = [c for c in cells if c not in ((5, 0, 5), (5, 1, 5))]
    assert one["cells"] == sorted(index(*c) for c in rest)


def test_two_whose_crowns_meet_share_no_leaf():
    one, two = found(tree(x=3) | tree(x=6))
    assert not set(one["cells"]) & set(two["cells"])


@pytest.mark.parametrize(
    "change",
    [
        {(5, 0, 5): "minecraft:stone"},  # nothing grows on it
        {(6, 3, 5): LOG.format("oak")},  # a branch
        {(6, 2, 5): "minecraft:oak_fence"},  # something in the way
        {(4, 4, 5): "minecraft:lantern"},  # hung in the crown
    ],
)
def test_one_somebody_shaped_is_built_as_drawn(change):
    assert found(tree() | change) == []


def test_other_wood_and_other_heights_are_built_as_drawn():
    assert found(tree("cherry")) == []
    assert found(tree("oak", 9)) == []
    bare = {c: s for c, s in tree().items() if not s.endswith("_leaves")}
    assert found(bare) == []


def test_a_crown_cut_by_the_edge_still_counts():
    cells = {c: s for c, s in tree(x=0).items() if c[0] >= 0}
    (one,) = found(cells)
    assert one["cell"] == index(0, 1, 5)
