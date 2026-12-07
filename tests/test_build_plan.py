import base64
import struct

import pytest

from mclab import build_plan as bp

AIR = "minecraft:air"
PLANKS = "minecraft:oak_planks"
COBBLE = "minecraft:cobblestone"
DOOR_LO = (
    "minecraft:oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]"
)


def make_build(cells, size):
    sx, sy, sz = size
    palette = [AIR]
    idx = []
    for y in range(sy):
        for z in range(sz):
            for x in range(sx):
                s = cells.get((x, y, z), AIR)
                if s not in palette:
                    palette.append(s)
                idx.append(palette.index(s))
    raw = struct.pack(f"<{len(idx)}H", *idx)
    return {
        "schema": 1,
        "name": "t",
        "size": list(size),
        "palette": palette,
        "blocks": base64.b64encode(raw).decode(),
    }


def test_rotation_and_mirror_of_states():
    one = lambda s: make_build({(0, 0, 0): s}, (1, 1, 1))  # noqa: E731
    stair = "minecraft:oak_stairs[facing=north,half=bottom,shape=inner_left]"
    t90 = bp.Template.from_build(one(stair), (0, 0, 0), 90)
    assert "facing=east" in t90.cells[(0, 0, 0)]
    tm = bp.Template.from_build(one(stair.replace("north", "east")), (0, 0, 0), 0, True)
    assert (
        "facing=west" in tm.cells[(0, 0, 0)]
        and "shape=inner_right" in tm.cells[(0, 0, 0)]
    )
    tm = bp.Template.from_build(one(DOOR_LO), (0, 0, 0), 0, True)
    assert "hinge=right" in tm.cells[(0, 0, 0)]
    assert "axis=z" in bp.transform_state("minecraft:oak_log[axis=x]", 1, False)
    assert "rotation=4" in bp.transform_state(
        "minecraft:oak_sign[rotation=0]", 1, False
    )
    assert "rotation=12" in bp.transform_state(
        "minecraft:oak_sign[rotation=4]", 0, True
    )
    fence = "minecraft:oak_fence[north=true,east=false,south=false,west=false]"
    assert "east=true" in bp.transform_state(fence, 1, False)
    assert "shape=north_west" in bp.transform_state(
        "minecraft:rail[shape=north_east]", 0, True
    )
    assert "shape=east_west" in bp.transform_state(
        "minecraft:rail[shape=north_south]", 1, False
    )
    assert "shape=ascending_south" in bp.transform_state(
        "minecraft:rail[shape=ascending_east]", 1, False
    )
    assert "type=right" in bp.transform_state("minecraft:chest[type=left]", 0, True)
    assert (
        bp.transform_state("minecraft:chest[foo=bar]", 1, True)
        == "minecraft:chest[foo=bar]"
    )


def test_rotation_moves_cells_clockwise():
    b = make_build({(0, 0, 0): COBBLE, (1, 0, 0): PLANKS}, (2, 1, 1))
    t = bp.Template.from_build(b, (0, 0, 0), 90)
    assert t.size == (1, 1, 2)
    assert (
        t.cells[(0, 0, 0)] == COBBLE and t.cells[(0, 0, 1)] == PLANKS
    )  # west end -> north end


def test_a_template_sits_at_its_origin_and_keeps_its_name():
    b = make_build({(0, 0, 0): COBBLE}, (2, 2, 1))
    t = bp.Template.from_build(b, (10, 64, -5))
    assert t.origin == (10, 64, -5) and t.name == "t" and t.size == (2, 2, 1)
    assert t.cells[(10, 64, -5)] == COBBLE and t.cells[(11, 65, -5)] == AIR


def test_a_rotation_off_the_quarter_turns_is_refused():
    with pytest.raises(ValueError, match="rotation"):
        bp.Template.from_build(make_build({}, (1, 1, 1)), (0, 0, 0), 45)


def test_the_site_is_the_footprint_grown_by_the_margin():
    t = bp.Template.from_build(make_build({}, (3, 2, 4)), (10, 64, 20))
    site = bp.site_area(t, 2)
    assert (site.x0, site.x1, site.z0, site.z1) == (8, 14, 18, 25)
    assert (site.ground_y, site.top_y, site.margin) == (63, 65, 2)
    assert len(list(site.columns())) == 7 * 8


@pytest.mark.parametrize("margin", [-1, True, 1.5])
def test_a_site_margin_must_be_a_whole_number_of_blocks(margin):
    t = bp.Template.from_build(make_build({}, (1, 1, 1)), (0, 0, 0))
    with pytest.raises(ValueError, match="margin"):
        bp.site_area(t, margin)


@pytest.mark.parametrize(
    ("state", "wet"),
    [
        ("minecraft:water[level=0]", True),
        ("minecraft:kelp_plant", True),
        ("minecraft:oak_stairs[waterlogged=true]", True),
        ("minecraft:oak_stairs[waterlogged=false]", False),
        ("minecraft:stone", False),
        (None, False),
    ],
)
def test_wet_states_are_fluids_water_plants_and_waterlogged_blocks(state, wet):
    assert bp.is_wet(state) is wet
