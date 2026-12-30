"""What a schematic says is in, on or written on a block, in the build file (#106)."""

import json

import pytest

from mclab import block_data, schematic
from mclab.block_data import read_tile, split_key
from mclab.schematic import AIR, Schematic, from_build_json, to_build_json

NAMED = 'minecraft:stone{"minecraft:custom_name":"Item filter"}'


def tile(kind, **data):
    return {"id": f"minecraft:{kind}", "x": 0, "y": 0, "z": 0, **data}


def stack(slot, item, count=1, **components):
    made = {"Slot": slot, "id": f"minecraft:{item}", "count": count}
    if components:
        made["components"] = {f"minecraft:{k}": v for k, v in components.items()}
    return made


def text(*lines, color="black", glow=0):
    lines = [*lines, "", "", "", ""][:4]
    return {"messages": lines, "color": color, "has_glowing_text": glow}


# ------------------------------------------------------------ item keys


def test_a_plain_item_is_its_id():
    assert block_data.item_key({"id": "minecraft:stone", "count": 3}) == (
        "minecraft:stone"
    )


def test_an_item_with_data_carries_it_sorted_and_compact():
    a = stack(0, "stone", lore=["b"], custom_name="Item filter")
    b = stack(0, "stone", custom_name="Item filter", lore=["b"])
    assert block_data.item_key(a) == block_data.item_key(b)
    assert block_data.item_key(stack(0, "stone", custom_name="Item filter")) == NAMED


def test_wear_is_not_part_of_what_an_item_is():
    worn = stack(0, "iron_axe", damage=78, repair_cost=3)
    assert block_data.item_key(worn) == "minecraft:iron_axe"


def test_a_key_splits_into_its_id_and_its_data():
    assert split_key("minecraft:stone") == ("minecraft:stone", {})
    assert split_key(NAMED) == (
        "minecraft:stone",
        {"minecraft:custom_name": "Item filter"},
    )


# ---------------------------------------------------------- block by block


def test_a_container_keeps_each_slot():
    data, flags = read_tile(
        "minecraft:hopper[facing=down]",
        tile(
            "hopper",
            Items=[stack(1, "stone", custom_name="Item filter"), stack(0, "dirt", 41)],
        ),
    )
    assert data == {"slots": [[0, "minecraft:dirt", 41], [1, NAMED, 1]]}
    assert flags == []


@pytest.mark.parametrize("kind", ["chest", "barrel", "dispenser", "comparator", "bed"])
def test_nothing_in_it_is_nothing_to_say(kind):
    assert read_tile(f"minecraft:{kind}", tile(kind, Items=[])) == (None, [])


def test_what_a_furnace_made_cannot_be_put_in():
    data, flags = read_tile(
        "minecraft:furnace[facing=north,lit=false]",
        tile("furnace", Items=[stack(1, "coal", 8), stack(2, "glass", 5)]),
    )
    assert data == {"slots": [[1, "minecraft:coal", 8]]}
    assert [f["reason"] for f in flags] == ["output_slot"]


def test_food_on_a_campfire_is_left_out():
    data, flags = read_tile(
        "minecraft:campfire", tile("campfire", Items=[stack(0, "beef")])
    )
    assert data is None
    assert [f["reason"] for f in flags] == ["cooks_away"]


def test_a_sign_keeps_the_sides_that_say_something():
    data, _ = read_tile(
        "minecraft:oak_sign[rotation=0]",
        tile(
            "sign",
            is_waxed=1,
            front_text=text("A", "B", color="orange", glow=1),
            back_text=text(color="red"),
        ),
    )
    assert data == {
        "sign": {
            "front": {"lines": ["A", "B", "", ""], "color": "orange", "glow": True},
            "waxed": True,
        }
    }


def test_styled_sign_text_is_read_as_its_words():
    line = {"text": "Hot ", "color": "red", "extra": [{"text": "tub"}, "!"]}
    data, _ = read_tile("minecraft:oak_sign", tile("sign", front_text=text(line)))
    assert data["sign"]["front"]["lines"][0] == "Hot tub!"


def test_a_blank_sign_says_nothing():
    blank = tile("sign", is_waxed=0, front_text=text(), back_text=text())
    assert read_tile("minecraft:oak_sign", blank) == (None, [])


def test_a_banner_is_the_banner_item_with_its_patterns():
    patterns = [{"pattern": "minecraft:border", "color": "white"}]
    data, _ = read_tile(
        "minecraft:blue_wall_banner[facing=north]", tile("banner", patterns=patterns)
    )
    assert split_key(data["item"]) == (
        "minecraft:blue_banner",
        {"minecraft:banner_patterns": patterns},
    )
    assert read_tile("minecraft:blue_banner", tile("banner", patterns=[])) == (None, [])


def test_a_pot_is_the_pot_item_with_its_sherds():
    sherds = ["minecraft:heartbreak_pottery_sherd", "minecraft:brick"] + [
        "minecraft:brick"
    ] * 2
    data, _ = read_tile("minecraft:decorated_pot", tile("decorated_pot", sherds=sherds))
    assert split_key(data["item"]) == (
        "minecraft:decorated_pot",
        {
            "minecraft:pot_decorations": {
                "back": "minecraft:heartbreak_pottery_sherd",
                "left": "minecraft:brick",
                "right": "minecraft:brick",
                "front": "minecraft:brick",
            }
        },
    )


def test_a_pot_already_naming_its_sides_keeps_them():
    sherds = {"front": {"id": "minecraft:howl_pottery_sherd"}}
    data, _ = read_tile("minecraft:decorated_pot", tile("decorated_pot", sherds=sherds))
    assert split_key(data["item"])[1] == {"minecraft:pot_decorations": sherds}
    plain = tile("decorated_pot", sherds={"back": {"id": "minecraft:brick"}})
    assert read_tile("minecraft:decorated_pot", plain) == (None, [])


def test_a_pot_of_plain_bricks_is_a_plain_pot():
    bricks = tile("decorated_pot", sherds=["minecraft:brick"] * 4)
    assert read_tile("minecraft:decorated_pot", bricks) == (None, [])


def test_a_lectern_holds_its_book_in_slot_0():
    book = {"id": "minecraft:writable_book", "count": 1}
    data, _ = read_tile("minecraft:lectern[has_book=true]", tile("lectern", Book=book))
    assert data == {"slots": [[0, "minecraft:writable_book", 1]]}


def test_a_jukebox_holds_its_disc_in_slot_0():
    disc = {"id": "minecraft:music_disc_cat", "count": 1}
    data, _ = read_tile("minecraft:jukebox", tile("jukebox", RecordItem=disc))
    assert data == {"slots": [[0, "minecraft:music_disc_cat", 1]]}


def test_a_named_chest_is_placed_from_a_named_item():
    data, _ = read_tile("minecraft:chest", tile("chest", CustomName="Loot"))
    assert data == {"item": 'minecraft:chest{"minecraft:custom_name":"Loot"}'}


def test_items_saved_before_components_are_flagged_not_guessed():
    old = tile("chest", Items=[{"Slot": 0, "id": "minecraft:stone", "Count": 1}])
    data, flags = read_tile("minecraft:chest", old)
    assert data is None
    assert [f["reason"] for f in flags] == ["old_item_data"]


# --------------------------------------------------------- the build file


def made(data):
    return Schematic(
        name="t",
        source="t",
        data_version=4671,
        size=(3, 1, 1),
        palette=(AIR, "minecraft:chest", "minecraft:blue_banner[rotation=0]"),
        cells=(1, 2, 1),
        data=data,
    )


BANNER = 'minecraft:blue_banner{"minecraft:banner_patterns":[]}'
SIGN = {
    "front": {"lines": ["A", "", "", ""], "color": "red", "glow": True},
    "back": {"lines": ["B", "", "", ""], "color": "black", "glow": False},
    "waxed": True,
}


def test_the_build_file_lists_each_item_once_and_round_trips():
    data = {
        0: {"slots": [[0, NAMED, 1], [4, NAMED, 1], [5, "minecraft:dirt", 9]]},
        1: {"item": BANNER},
        2: {"slots": [[0, "minecraft:dirt", 64]]},
    }
    build = to_build_json(made(data))
    assert build["items"] == [NAMED, "minecraft:dirt", BANNER]
    assert build["data"] == [
        {"cell": 0, "slots": [[0, 0, 1], [4, 0, 1], [5, 1, 9]]},
        {"cell": 1, "item": 2},
        {"cell": 2, "slots": [[0, 1, 64]]},
    ]
    assert from_build_json(json.loads(json.dumps(build))).data == data


@pytest.mark.parametrize(
    "next_one, mob",
    [
        ({"entity": {"id": "minecraft:zombie"}}, "minecraft:zombie"),
        ({"id": "minecraft:cave_spider"}, "minecraft:cave_spider"),
        ({"id": "Skeleton".lower()}, "minecraft:skeleton"),
    ],
)
def test_a_spawner_keeps_its_mob(next_one, mob):
    data, flags = read_tile("minecraft:spawner", {"SpawnData": next_one})
    assert (data, flags) == ({"spawns": mob}, [])
    build = to_build_json(made({0: data}))
    assert from_build_json(json.loads(json.dumps(build))).data == {0: data}


def test_a_spawner_without_a_mob_says_nothing():
    assert read_tile("minecraft:spawner", {"SpawnData": {"entity": {}}}) == (None, [])
    assert read_tile("minecraft:spawner", {}) == (None, [])


def test_a_build_without_data_has_no_data_section():
    build = to_build_json(made({}))
    assert "items" not in build and "data" not in build
    assert from_build_json(build).data == {}


def test_the_materials_count_what_goes_in_and_on():
    data = {
        0: {"slots": [[0, NAMED, 1], [5, "minecraft:dirt", 9]]},
        1: {"item": BANNER},
        2: {"sign": SIGN},
    }
    assert to_build_json(made(data))["materials"] == {
        "minecraft:dirt": 9,
        "minecraft:chest": 2,
        BANNER: 1,
        NAMED: 1,
        "minecraft:red_dye": 1,
        "minecraft:glow_ink_sac": 1,
        "minecraft:honeycomb": 1,
    }


def test_a_renamed_id_is_renamed_inside_the_data_too():
    boxed = 'minecraft:chain{"minecraft:container":[{"item":{"id":"minecraft:chain"}}]}'
    schem = made({0: {"slots": [[0, boxed, 1], [1, "minecraft:chain", 2]]}})
    up, _ = schematic.upgrade_ids(
        schem, {"minecraft:iron_chain": {}, "minecraft:chest": {}}
    )
    assert up.data[0]["slots"] == [
        [0, boxed.replace("minecraft:chain", "minecraft:iron_chain"), 1],
        [1, "minecraft:iron_chain", 2],
    ]


def test_data_outside_the_box_is_refused():
    build = to_build_json(made({0: {"item": BANNER}}))
    build["data"][0]["cell"] = 3
    with pytest.raises(ValueError, match="outside"):
        from_build_json(build)


def test_the_dome_keeps_its_filters_signs_and_pots():
    schem = schematic.load_schematic(
        "tests/fixtures/schematics/survival-base-dome-26fd94ff.litematic"
    )
    filled = [d for d in schem.data.values() if "slots" in d]
    assert len(filled) == 1702
    assert sum(NAMED == key for d in filled for _, key, _ in d["slots"]) > 1000
    assert sum("sign" in d for d in schem.data.values()) == 91
    pots = [
        d
        for d in schem.data.values()
        if d.get("item", "").startswith("minecraft:decorated_pot")
    ]
    assert len(pots) == 3
