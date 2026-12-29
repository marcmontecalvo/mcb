# ruff: noqa: E501
"""Item frames, armor stands, paintings and minecarts of a schematic (#109)."""

import json
from collections import Counter

import pytest

from mclab import schematic
from mclab.entity_data import entity_materials, lead_for, read_entities
from mclab.schematic import AIR, Schematic, from_build_json, to_build_json

SIZE = (4, 3, 5)
RAIL = "minecraft:powered_rail[powered=false]"


def read(*entities, origin=(0, 0, 0), state=AIR):
    return read_entities(entities, origin, SIZE, lambda cell: state)


def frame(x=1, y=1, z=2, facing=3, **more):
    return {
        "id": "minecraft:item_frame",
        "TileX": x,
        "TileY": y,
        "TileZ": z,
        "Facing": facing,
        "block_pos": [900, 70, 900],  # where it stood in its own world
        "Pos": [x + 0.5, y + 0.5, z + 0.03],
        **more,
    }


def at(kind, x, y, z, **more):
    return {"id": f"minecraft:{kind}", "Pos": [x, y, z], **more}


def test_a_frame_has_its_cell_its_side_and_its_item_as_turned():
    item = {
        "id": "minecraft:iron_pickaxe",
        "count": 1,
        "components": {
            "minecraft:damage": 9,
            "minecraft:enchantments": {"minecraft:mending": 1},
        },
    }
    placed, flags = read(frame(Item=item, ItemRotation=2))
    assert placed == [
        {
            "type": "minecraft:item_frame",
            "cell": (1 * 5 + 2) * 4 + 1,
            "facing": "south",
            "item": 'minecraft:iron_pickaxe{"minecraft:enchantments":{"minecraft:mending":1}}',
            "turns": 2,
        }
    ]
    assert flags == []


@pytest.mark.parametrize(
    ("facing", "name"), enumerate(("down", "up", "north", "south", "west", "east"))
)
def test_a_frame_hangs_on_any_side(facing, name):
    assert read(frame(facing=facing))[0][0]["facing"] == name


def test_an_empty_frame_is_just_a_frame():
    ((only,), _) = read(frame(ItemRotation=0))
    assert set(only) == {"type", "cell", "facing"}


def test_positions_count_from_the_regions_own_corner():
    """A region of negative size is measured from its Position, at the far end."""
    ((only,), _) = read(frame(-2, 1, -3), origin=(3, 0, 4))
    assert only["cell"] == (1 * 5 + 1) * 4 + 1


def test_what_no_player_can_make_of_a_frame_is_flagged_and_the_frame_stays():
    placed, flags = read(frame(Invisible=1), frame(x=2, Invisible=1, Fixed=1))
    assert len(placed) == 2
    assert [(f["state"], f["reason"], f["count"]) for f in flags] == [
        ("minecraft:item_frame", "invisible", 2)
    ]


@pytest.mark.parametrize(
    ("facing", "name"), enumerate(("south", "west", "north", "east"))
)
def test_a_painting_has_its_picture_and_its_side(facing, name):
    painting = at("painting", 1.0, 2.0, 2.03, TileX=1, TileY=1, TileZ=2)
    painting |= {"facing": facing, "variant": "minecraft:orb"}
    assert read(painting)[0] == [
        {
            "type": "minecraft:painting",
            "cell": 29,
            "facing": name,
            "variant": "minecraft:orb",
        }
    ]


def test_an_armor_stand_has_its_turn_and_what_it_wears():
    stand = at(
        "armor_stand",
        1.5,
        1.0,
        2.5,
        Rotation=[-90.0, 0.0],
        equipment={
            "head": {"id": "minecraft:golden_helmet", "count": 1},
            "feet": {"id": "minecraft:golden_boots", "count": 1},
        },
    )
    assert read(stand) == (
        [
            {
                "type": "minecraft:armor_stand",
                "cell": 29,
                "yaw": 270,
                "worn": {
                    "feet": "minecraft:golden_boots",
                    "head": "minecraft:golden_helmet",
                },
            }
        ],
        [],
    )


def test_a_stand_turns_to_the_nearest_of_eight_ways():
    stand = at("armor_stand", 1.5, 1.0, 2.5, Rotation=[100.0, 0.0])
    placed, flags = read(stand)
    assert placed[0]["yaw"] == 90
    assert [f["reason"] for f in flags] == ["posed"]


@pytest.mark.parametrize(
    "odd",
    [{"Small": 1}, {"ShowArms": 1}, {"NoBasePlate": 1}, {"Invisible": 1}]
    + [{"Pose": {"Head": [10.0, 0.0, 0.0]}}],
)
def test_a_stand_only_commands_make_is_flagged_and_stands_plain(odd):
    placed, flags = read(at("armor_stand", 1.5, 1.0, 2.5, Rotation=[0.0, 0.0], **odd))
    assert placed == [{"type": "minecraft:armor_stand", "cell": 29, "yaw": 0}]
    assert [f["reason"] for f in flags] == ["posed"]


def test_what_a_stand_holds_in_its_hands_is_flagged():
    sword = {"mainhand": {"id": "minecraft:iron_sword", "count": 1}}
    stand = at("armor_stand", 1.5, 1.0, 2.5, Rotation=[0.0, 0.0], equipment=sword)
    placed, flags = read(stand)
    assert "worn" not in placed[0]
    assert [f["reason"] for f in flags] == ["no_arms"]


def test_a_cart_stands_on_its_rail_with_what_it_carries():
    coal = {"id": "minecraft:coal", "count": 3, "Slot": 1}
    cart = at("hopper_minecart", 1.24, 1.06, 2.5, Items=[coal])
    assert read(cart, state=RAIL) == (
        [
            {
                "type": "minecraft:hopper_minecart",
                "cell": 29,
                "slots": [[1, "minecraft:coal", 3]],
            }
        ],
        [],
    )


def test_a_cart_off_the_rails_cannot_be_placed():
    placed, flags = read(at("minecart", 1.5, 1.0, 2.5), state="minecraft:water")
    assert placed == []
    assert [(f["state"], f["reason"]) for f in flags] == [
        ("minecraft:minecart", "no_rail")
    ]


def test_an_animal_has_its_cell_and_a_sheep_its_color():
    placed, flags = read(
        at("cow", 1.4, 1, 1.9, Health=10.0),
        at("sheep", 2.2, 1, 1.1, Health=8.0, Color=7),
        at("sheep", 3.2, 1, 1.1, Health=8.0),
    )
    cell = (1 * 5 + 1) * 4
    assert placed == [
        {"type": "minecraft:cow", "cell": cell + 1, "alive": True},
        {"type": "minecraft:sheep", "cell": cell + 2, "alive": True, "item": "minecraft:gray_dye"},
        {"type": "minecraft:sheep", "cell": cell + 3, "alive": True, "item": "minecraft:white_dye"},
    ]  # fmt: skip
    assert flags == []


def test_only_somebodys_wolf_or_cat_is_tamed():
    owner = {"Owner": [1, 2, 3, 4], "Health": 8.0}
    placed, _ = read(
        at("wolf", 0, 1, 1, **owner),
        at("cat", 1, 1, 1, **owner),
        at("wolf", 2, 1, 1, Health=8.0),
        at("parrot", 3, 1, 1, **owner),
    )
    assert [e.get("item") for e in placed] == [
        "minecraft:bone",
        "minecraft:cod",
        None,
        None,
    ]


def test_what_an_animal_carries_is_the_owners_to_add():
    placed, flags = read(
        at("horse", 1, 1, 1, equipment={"saddle": {"id": "minecraft:saddle"}}),
        at("donkey", 1, 1, 1, ChestedHorse=1),
        at("pig", 1, 1, 1, CustomName="Bacon"),
        at("horse", 1, 1, 1, drop_chances={"chest": 0.0}),
    )
    assert len(placed) == 4
    assert {(f["state"], f["reason"], f["count"]) for f in flags} == {
        ("minecraft:horse", "plain_animal", 1),
        ("minecraft:donkey", "plain_animal", 1),
        ("minecraft:pig", "plain_animal", 1),
    }


def test_monsters_boats_and_dropped_items_are_left_out():
    placed, flags = read(
        at("zombie", 1, 1, 1, Health=10.0),
        at("bat", 1, 1, 1, Health=6.0),
        at("oak_boat", 1, 1, 1),
        at("item", 1, 1, 1),
        at("arrow", 1, 1, 1),
        at("cow", 9, 1, 1, Health=10.0),
    )
    assert placed == []
    assert [(f["state"], f["reason"]) for f in flags] == [
        ("minecraft:bat", "not_kept"),
        ("minecraft:cow", "outside"),
        ("minecraft:oak_boat", "not_built"),
        ("minecraft:zombie", "not_kept"),
    ]


def test_animals_take_a_golems_blocks_a_dye_and_one_lead_for_all():
    def alive(kind, **more):
        return {"type": f"minecraft:{kind}", "cell": 1, "alive": True, **more}

    assert entity_materials(alive("cow")) == {}
    assert entity_materials(alive("snow_golem")) == {
        "minecraft:snow_block": 2,
        "minecraft:carved_pumpkin": 1,
    }
    assert entity_materials(alive("sheep", item="minecraft:white_dye")) == {}
    assert entity_materials(alive("sheep", item="minecraft:red_dye")) == {
        "minecraft:red_dye": 1
    }
    assert entity_materials(alive("wolf", item="minecraft:bone")) == {
        "minecraft:bone": 8
    }
    assert lead_for([alive("cow"), alive("pig")]) == {"minecraft:lead": 1}
    assert lead_for([alive("squid"), alive("snow_golem")]) == {}
    assert lead_for(THINGS[:4]) == {}


def test_an_item_saved_before_components_is_flagged_not_guessed():
    placed, flags = read(frame(Item={"id": "minecraft:stone", "Count": 1}))
    assert "item" not in placed[0]
    assert [f["reason"] for f in flags] == ["old_item_data"]


def test_outside_the_box_is_refused():
    with pytest.raises(ValueError, match="outside"):
        read(frame(x=9))


# ------------------------------------------------------------- the build file

THINGS = (
    {"type": "minecraft:item_frame", "cell": 5, "facing": "up", "item": 'minecraft:stone{"a":1}'},
    {"type": "minecraft:armor_stand", "cell": 6, "yaw": 45, "worn": {"head": "minecraft:chain"}},
    {"type": "minecraft:hopper_minecart", "cell": 7, "slots": [[0, "minecraft:chain", 9]]},
    {"type": "minecraft:painting", "cell": 8, "facing": "east", "variant": "minecraft:orb"},
    {"type": "minecraft:sheep", "cell": 9, "alive": True, "item": "minecraft:red_dye"},
)  # fmt: skip


def made(entities=THINGS, data=None):
    return Schematic(
        name="t",
        source="t",
        data_version=1,
        size=SIZE,
        palette=(AIR,),
        cells=(0,) * 60,
        data=data or {},
        entities=entities,
    )


def test_the_build_file_shares_one_item_list_and_round_trips():
    schem = made(data={3: {"slots": [[0, "minecraft:chain", 2]]}})
    build = json.loads(json.dumps(to_build_json(schem)))
    assert build["items"] == [
        "minecraft:chain",
        'minecraft:stone{"a":1}',
        "minecraft:red_dye",
    ]
    assert [e.get("item") for e in build["entities"]] == [1, None, None, None, 2]
    assert build["entities"][1]["worn"] == {"head": 0}
    assert build["entities"][2]["slots"] == [[0, 0, 9]]
    back = from_build_json(build)
    assert back.entities == schem.entities
    assert back.data == schem.data


def test_a_build_without_entities_has_no_such_section():
    assert "entities" not in to_build_json(made(entities=()))


def test_the_materials_count_the_entity_and_what_is_on_it():
    want = Counter(
        {
            "minecraft:item_frame": 1,
            'minecraft:stone{"a":1}': 1,
            "minecraft:armor_stand": 1,
            "minecraft:chain": 10,
            "minecraft:hopper_minecart": 1,
            "minecraft:painting": 1,
            "minecraft:red_dye": 1,
        }
    )
    assert sum((entity_materials(e) for e in THINGS), Counter()) == want
    want["minecraft:lead"] = 1
    assert Counter(to_build_json(made())["materials"]) == want


def test_a_renamed_item_is_renamed_on_an_entity_too():
    pack = {"minecraft:iron_chain": {}, AIR: {}}
    schem, _ = schematic.upgrade_ids(made(), pack)
    assert schem.entities[1]["worn"] == {"head": "minecraft:iron_chain"}
    assert schem.entities[2]["slots"] == [[0, "minecraft:iron_chain", 9]]


def test_an_entity_outside_the_box_of_a_build_file_is_refused():
    build = to_build_json(made())
    build["entities"][0]["cell"] = 60
    with pytest.raises(ValueError, match="outside"):
        from_build_json(build)


@pytest.mark.parametrize(
    ("build_file", "want"),
    [
        (
            "dome-base",
            {
                "item_frame": 417,
                "armor_stand": 20,
                "hopper_minecart": 4,
                "chicken": 15,
                "bee": 10,
                "horse": 3,
                "skeleton_horse": 1,
                "sheep": 3,
                "wolf": 3,
                "cow": 2,
                "pig": 1,
                "squid": 3,
                "snow_golem": 2,
            },
        ),
        (
            "tower-large",
            {"item_frame": 22, "glow_item_frame": 1, "armor_stand": 15, "painting": 10},
        ),
    ],
)
def test_the_big_builds_keep_their_frames_stands_paintings_carts_and_animals(
    build_file, want
):
    path = f"tests/fixtures/schematics/{build_file}.build.json"
    with open(path, encoding="utf-8") as f:
        build = json.load(f)
    schem = from_build_json(build)
    got = Counter(e["type"].removeprefix("minecraft:") for e in schem.entities)
    assert got == want
    assert build["materials"]["minecraft:item_frame"] >= want["item_frame"]
