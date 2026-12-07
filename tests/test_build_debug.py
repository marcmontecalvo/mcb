from types import SimpleNamespace

import pytest

from mclab.build_debug import place_preview, preview_cells


def test_preview_translates_air_and_batches_without_inventory_changes():
    template = SimpleNamespace(
        cells={(i, 64, 0): "minecraft:stone" for i in range(130)}
    )
    template.cells[(0, 65, 0)] = "minecraft:air"
    cells = preview_cells(template, (0, 0, 5))
    assert cells[(0, 65, 5)] == "minecraft:air"
    calls = []
    assert place_preview(cells, (0, 64, 0), lambda **f: calls.append(f)) == 131
    assert [len(c["place"]) for c in calls] == [64, 64, 3]
    assert all(set(c) == {"place"} for c in calls)


def test_preview_rejects_overlap_before_any_mutation():
    template = SimpleNamespace(cells={(0, 64, 0): "minecraft:stone"})
    with pytest.raises(ValueError, match="overlaps"):
        preview_cells(template, (0, 0, 0))
    with pytest.raises(ValueError, match="body"):
        place_preview(template.cells, (0, 64, 0), lambda **_: pytest.fail("mutated"))
