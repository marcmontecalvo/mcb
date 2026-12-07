"""Operator-only build comparison: the reference copy placed beside an attempt."""

from mclab.build_checkpoint import KIT_PLACE_MAX


def preview_cells(template, offset):
    """Translate every template cell, including air, outside the attempt bounds."""
    if len(offset) != 3 or any(type(v) is not int for v in offset):
        raise ValueError("preview offset requires three integers")
    source = set(template.cells)
    moved = {
        tuple(p[i] + offset[i] for i in range(3)): state
        for p, state in template.cells.items()
    }
    if source & moved.keys():
        raise ValueError("preview overlaps the build template")
    return moved


def place_preview(cells, feet, kit):
    """Kit in batches without changing inventory; never overwrite the body."""
    own = {tuple(feet), (feet[0], feet[1] + 1, feet[2])}
    if own & cells.keys():
        raise ValueError("preview overlaps the body")
    places = [
        {"state": state, "offset": [p[i] - feet[i] for i in range(3)]}
        for p, state in sorted(cells.items())
    ]
    for i in range(0, len(places), KIT_PLACE_MAX):
        kit(place=places[i : i + KIT_PLACE_MAX])
    return len(places)
