import base64
import gzip
import json
import math
import sys
from collections import Counter
from dataclasses import replace
from pathlib import Path

import pytest

from mclab import cli, nbt, schematic, terrain
from mclab.block_data import data_materials
from mclab.entity_data import entity_materials
from mclab.schematic import AIR, load_litematic, state_materials


def pack_independent(indices, bits):
    """Straightforward packing: one big integer, entry i at bit offset i*bits."""
    big = 0
    for i, value in enumerate(indices):
        big |= value << (i * bits)
    total = -(-len(indices) * bits // 64)
    longs = [(big >> (64 * k)) & (2**64 - 1) for k in range(total)]
    return [v - 2**64 if v >= 2**63 else v for v in longs]  # signed like NBT


def vec(x, y, z):
    return (
        nbt.COMPOUND,
        {k: (nbt.INT, v) for k, v in zip("xyz", (x, y, z), strict=True)},
    )


def region(pos, size, states, indices):
    palette = []
    for name, props in states:
        entry = {"Name": (nbt.STRING, name)}
        if props:
            entry["Properties"] = (
                nbt.COMPOUND,
                {k: (nbt.STRING, v) for k, v in props.items()},
            )
        palette.append(entry)
    bits = max(2, math.ceil(math.log2(len(states))))
    return (
        nbt.COMPOUND,
        {
            "Position": vec(*pos),
            "Size": vec(*size),
            "BlockStatePalette": (nbt.LIST, (nbt.COMPOUND, palette)),
            "BlockStates": (nbt.LONG_ARRAY, pack_independent(indices, bits)),
        },
    )


def write_litematic(path, regions, version=6):
    root = {
        "Version": (nbt.INT, version),
        "MinecraftDataVersion": (nbt.INT, 4671),
        "Metadata": (nbt.COMPOUND, {"Name": (nbt.STRING, "Test")}),
        "Regions": (nbt.COMPOUND, regions),
    }
    path.write_bytes(nbt.dumps(root))
    return path


STATES = [(AIR, None)] + [(f"minecraft:block_{i}", None) for i in range(1, 11)]


def test_bit_spanning_matches_independent_packer(tmp_path):
    # 11 palette entries -> 4 bits; 27 cells * 4 = 108 bits, spans longs
    indices = [(i * 7 + 3) % 11 for i in range(27)]
    path = write_litematic(
        tmp_path / "a.litematic", {"r": region((0, 0, 0), (3, 3, 3), STATES, indices)}
    )
    s = load_litematic(path)
    assert s.size == (3, 3, 3)
    for y in range(3):
        for z in range(3):
            for x in range(3):
                want = STATES[indices[(y * 3 + z) * 3 + x]][0]
                assert s.state_at(x, y, z) == want


def test_odd_bit_width_spans_longs(tmp_path):
    # 5 bits (17..32 entries): the 13th entry straddles the first long boundary
    states = [(AIR, None)] + [(f"minecraft:b{i}", None) for i in range(1, 20)]
    indices = [i % 20 for i in range(60)]
    path = write_litematic(
        tmp_path / "b.litematic", {"r": region((0, 0, 0), (60, 1, 1), states, indices)}
    )
    s = load_litematic(path)
    assert [s.state_at(x, 0, 0) for x in range(60)] == [states[i][0] for i in indices]
    assert any((i * 5) % 64 + 5 > 64 for i in range(60))  # the test really spans


def test_negative_size_and_two_regions_merge(tmp_path):
    stone, dirt = ("minecraft:stone", None), ("minecraft:dirt", None)
    # a: Position (10,5,0), size (-2,1,1) covers x 9..10
    a = region((10, 5, 0), (-2, 1, 1), [(AIR, None), stone], [1, 1])
    # b: Position (12,5,0), size (1,1,-2) covers x 12, z -1..0
    b = region((12, 5, 0), (1, 1, -2), [(AIR, None), dirt], [1, 1])
    s = load_litematic(write_litematic(tmp_path / "m.litematic", {"a": a, "b": b}))
    assert s.size == (4, 1, 2)  # x 9..12, z -1..0; min corner (9, 5, -1)
    assert s.state_at(0, 0, 1) == "minecraft:stone"
    assert s.state_at(1, 0, 1) == "minecraft:stone"
    assert s.state_at(3, 0, 0) == "minecraft:dirt"
    assert s.state_at(3, 0, 1) == "minecraft:dirt"
    assert s.state_at(2, 0, 0) == AIR  # gap between regions


def test_states_sorted_and_air_variants_normalised(tmp_path):
    states = [
        ("minecraft:cave_air", None),
        ("minecraft:oak_stairs", {"half": "bottom", "facing": "north"}),
    ]
    path = write_litematic(
        tmp_path / "s.litematic", {"r": region((0, 0, 0), (2, 1, 1), states, [0, 1])}
    )
    s = load_litematic(path)
    assert s.palette[0] == AIR
    assert s.state_at(1, 0, 0) == "minecraft:oak_stairs[facing=north,half=bottom]"
    assert s.state_at(0, 0, 0) == AIR


def test_unsupported_version(tmp_path):
    p = write_litematic(
        tmp_path / "v.litematic",
        {"r": region((0, 0, 0), (1, 1, 1), STATES, [0])},
        version=3,
    )
    with pytest.raises(ValueError):
        load_litematic(p)


def mat(state, blocks=None):
    items, flag = state_materials(state, blocks)
    return dict(items), flag


def test_special_cases():
    assert mat("minecraft:oak_slab[type=double]")[0] == {"minecraft:oak_slab": 2}
    assert mat("minecraft:oak_slab[type=top]")[0] == {"minecraft:oak_slab": 1}
    assert mat("minecraft:oak_door[half=lower]")[0] == {"minecraft:oak_door": 1}
    assert mat("minecraft:oak_door[half=upper]")[0] == {}
    assert mat("minecraft:lilac[half=upper]")[0] == {}
    assert mat("minecraft:oak_stairs[half=top]")[0] == {"minecraft:oak_stairs": 1}
    assert mat("minecraft:red_bed[part=foot]")[0] == {"minecraft:red_bed": 1}
    assert mat("minecraft:red_bed[part=head]")[0] == {}
    assert mat("minecraft:candle[candles=3]")[0] == {"minecraft:candle": 3}
    assert mat("minecraft:red_candle[candles=2]")[0] == {"minecraft:red_candle": 2}
    assert mat("minecraft:sea_pickle[pickles=4]")[0] == {"minecraft:sea_pickle": 4}
    assert mat("minecraft:snow[layers=5]")[0] == {"minecraft:snow": 5}
    assert mat("minecraft:wall_torch[facing=north]")[0] == {"minecraft:torch": 1}
    assert mat("minecraft:soul_wall_torch")[0] == {"minecraft:soul_torch": 1}
    assert mat("minecraft:redstone_wall_torch")[0] == {"minecraft:redstone_torch": 1}
    assert mat("minecraft:oak_wall_sign")[0] == {"minecraft:oak_sign": 1}
    assert mat("minecraft:oak_wall_hanging_sign")[0] == {
        "minecraft:oak_hanging_sign": 1
    }
    assert mat("minecraft:white_wall_banner")[0] == {"minecraft:white_banner": 1}
    assert mat("minecraft:skeleton_wall_skull")[0] == {"minecraft:skeleton_skull": 1}
    assert mat("minecraft:player_wall_head")[0] == {"minecraft:player_head": 1}
    assert mat("minecraft:cobblestone_wall")[0] == {"minecraft:cobblestone_wall": 1}
    assert mat("minecraft:water[level=0]")[0] == {"minecraft:water_bucket": 1}
    assert mat("minecraft:water[level=3]")[0] == {}
    assert mat("minecraft:lava[level=0]")[0] == {"minecraft:lava_bucket": 1}
    for air in ("air", "cave_air", "void_air"):
        assert mat("minecraft:" + air) == ({}, None)
    assert mat("minecraft:stone[waterlogged=true]")[0] == {"minecraft:stone": 1}


def test_flags():
    for block in (
        "piston_head",
        "moving_piston",
        "end_portal",
        "bubble_column",
    ):
        items, flag = mat("minecraft:" + block)
        assert items == {} and flag["reason"] == "no_item"
    items, flag = mat("minecraft:farmland[moisture=0]")
    assert items == {"minecraft:dirt": 1} and "hoe" in flag["how"]
    items, flag = mat("minecraft:dirt_path")
    assert items == {"minecraft:dirt": 1} and "shovel" in flag["how"]


def test_blocks_json_item_field_wins():
    blocks = {
        "minecraft:weird": {"item": "minecraft:strange"},
        "minecraft:ghost": {"item": None},
    }
    assert mat("minecraft:weird", blocks)[0] == {"minecraft:strange": 1}
    assert mat("minecraft:ghost", blocks)[1]["reason"] == "no_item"


def test_a_block_the_pack_does_not_have_is_flagged_not_counted():
    """A mod's block, or one from another game version, is kept as it is and reported;
    no item is made up for it."""
    blocks = {"minecraft:stone": {"item": "minecraft:stone"}}
    for state in ("create:shaft[axis=y]", "minecraft:not_a_block"):
        items, flag = mat(state, blocks)
        assert items == {}
        assert flag["reason"] == "unknown_block"
        assert "mod" in flag["how"]


def write_pack(path, *ids):
    path.mkdir()
    blocks = {i: {"item": i} for i in ids}
    (path / "blocks.json").write_text(json.dumps({"schema": 1, "blocks": blocks}))
    return path


def test_ids_the_game_renamed_are_upgraded_to_the_packs(tmp_path, capsys, monkeypatch):
    """A schematic from before 1.21.9 names iron chains minecraft:chain, and one from
    before 1.20.3 names short grass minecraft:grass. The game renames them when it loads
    such a file; the converter does the same, against the pack, and says so."""
    states = [
        (AIR, None),
        ("minecraft:chain", {"axis": "y", "waterlogged": "false"}),
        ("minecraft:iron_chain", {"axis": "y", "waterlogged": "false"}),
        ("minecraft:grass", None),
        ("minecraft:stone", None),
    ]
    src = write_litematic(
        tmp_path / "old.litematic",
        {"r": region((0, 0, 0), (5, 1, 1), states, [1, 2, 3, 4, 1])},
    )
    pack = write_pack(
        tmp_path / "pack",
        "minecraft:iron_chain",
        "minecraft:short_grass",
        "minecraft:stone",
    )
    out = tmp_path / "old.build.json"
    argv = ["mclab", "schematic", "convert", str(src), "-o", str(out)]
    monkeypatch.setattr(sys, "argv", [*argv, "--knowledge", str(pack)])
    assert cli.main() == 0
    printed = capsys.readouterr().out
    assert "RENAMED minecraft:chain -> minecraft:iron_chain" in printed
    built = json.loads(out.read_text())
    chain = "minecraft:iron_chain[axis=y,waterlogged=false]"
    assert built["palette"] == [AIR, chain, "minecraft:short_grass", "minecraft:stone"]
    schem = schematic.from_build_json(built)
    assert [schem.state_at(x, 0, 0) for x in range(5)] == [
        chain,
        chain,
        "minecraft:short_grass",
        "minecraft:stone",
        chain,
    ]
    assert built["renamed"] == {
        "minecraft:chain": "minecraft:iron_chain",
        "minecraft:grass": "minecraft:short_grass",
    }
    assert built["materials"] == {
        "minecraft:iron_chain": 3,
        "minecraft:short_grass": 1,
        "minecraft:stone": 1,
    }
    assert built["flags"] == []


def test_an_id_the_pack_still_has_is_not_renamed(tmp_path):
    src = write_litematic(
        tmp_path / "g.litematic",
        {
            "r": region(
                (0, 0, 0), (1, 1, 1), [(AIR, None), ("minecraft:grass", None)], [1]
            )
        },
    )
    pack = write_pack(tmp_path / "pack", "minecraft:grass", "minecraft:short_grass")
    built = schematic.convert(src, knowledge=pack)
    assert built["palette"] == [AIR, "minecraft:grass"]
    assert "renamed" not in built


def test_build_json_round_trip_and_cli(tmp_path, capsys, monkeypatch):
    states = [
        (AIR, None),
        ("minecraft:oak_slab", {"type": "double"}),
        ("minecraft:farmland", {"moisture": "0"}),
        ("minecraft:stone", None),
    ]
    indices = [1, 2, 3, 0, 1, 3, 3, 0]
    src = write_litematic(
        tmp_path / "h.litematic", {"r": region((0, 0, 0), (2, 2, 2), states, indices)}
    )
    pack = tmp_path / "pack"
    pack.mkdir()
    (pack / "blocks.json").write_text(
        json.dumps(
            {
                "schema": 1,
                "blocks": {
                    "minecraft:stone": {"item": "minecraft:cobblestone"},
                    "minecraft:oak_slab": {"item": "minecraft:oak_slab"},
                    "minecraft:farmland": {"item": "minecraft:farmland"},
                },
            }
        )
    )
    out = tmp_path / "h.build.json"
    argv = [
        "mclab",
        "schematic",
        "convert",
        str(src),
        "-o",
        str(out),
        "--knowledge",
        str(pack),
    ]
    monkeypatch.setattr(sys, "argv", argv)
    assert cli.main() == 0
    assert "minecraft:cobblestone" in capsys.readouterr().out
    data = json.loads(out.read_text())
    assert data["palette"][0] == AIR and data["size"] == [2, 2, 2]
    assert data["materials"] == {
        "minecraft:oak_slab": 4,
        "minecraft:cobblestone": 3,
        "minecraft:dirt": 1,
    }
    assert data["flags"][0]["count"] == 1
    back = schematic.from_build_json(data)
    original = load_litematic(src)
    assert back == original
    assert back.state_at(1, 1, 1) == AIR  # index 7 is air


HOUSE = "tests/fixtures/schematics/house-154fc7cd.litematic"


def test_real_house_matches_file_metadata_and_counts():
    schem = load_litematic(HOUSE)
    total = nbt.load(HOUSE)["Metadata"]["TotalBlocks"]
    materials, flags = schematic.material_list(schem)

    assert list(schem.size) == [21, 15, 14]
    assert sum(1 for i in schem.cells if schem.palette[i] != AIR) == total == 1227
    assert materials["minecraft:red_bed"] == 2  # foot halves only
    assert materials["minecraft:spruce_door"] == 2  # lower halves only
    assert materials["minecraft:oak_sign"] == 4  # wall signs
    assert materials["minecraft:flower_pot"] == 2
    assert materials["minecraft:blue_orchid"] == 1
    assert materials["minecraft:lily_of_the_valley"] == 1
    assert flags == []


def unpacked(build):
    """The build with its cells unpacked: another zlib packs them otherwise."""
    assert build["schema"] == 2
    cells = gzip.decompress(base64.b64decode(build["blocks"]))
    return {**build, "blocks": cells}


# The base is drawn with four faults: two rails that no cart leaves its stop on, a honey
# sorter whose redstone a honeycomb block cuts, and a fletching table lane without its
# repeater (docs/REDSTONE.md). They are corrected in the build files, not in the
# litematic: the cell, what the litematic has there and what the files have.
DUST = "minecraft:redstone_wire[east={},north={},power=0,south=side,west={}]"
CORRECTED = {
    (97, 4, 94): (
        "minecraft:powered_rail[powered=true,shape=east_west,waterlogged=false]",
        "minecraft:powered_rail[powered=true,shape=north_south,waterlogged=false]",
    ),
    (97, 4, 121): (
        "minecraft:detector_rail[powered=true,shape=north_south,waterlogged=false]",
        "minecraft:detector_rail[powered=true,shape=ascending_north,waterlogged=false]",
    ),
    (159, 14, 90): ("minecraft:honeycomb_block", "minecraft:yellow_stained_glass"),
    (159, 13, 90): (
        DUST.format("side", "side", "side"),
        DUST.format("none", "up", "none"),
    ),
    # the honeycomb block, powered by the dust, held this hopper still; its row runs
    (159, 15, 90): (
        "minecraft:hopper[enabled=false,facing=south]",
        "minecraft:hopper[enabled=true,facing=south]",
    ),
    (134, 15, 69): (
        "minecraft:air",
        "minecraft:repeater[delay=1,facing=east,locked=false,powered=false]",
    ),
    # what the repeater lies on
    (134, 14, 69): ("minecraft:air", "minecraft:grass_block[snowy=false]"),
}


def corrected(build):
    """A fresh conversion of the base, unpacked, with its faults put right."""
    build = unpacked(build)
    sx, _, sz = build["size"]
    cells, palette = bytearray(build["blocks"]), list(build["palette"])
    materials = Counter(build["materials"])
    for (x, y, z), (was, now) in CORRECTED.items():
        at = 2 * ((y * sz + z) * sx + x)
        assert palette[int.from_bytes(cells[at : at + 2], "little")] == was
        if now not in palette:
            palette.append(now)
        cells[at : at + 2] = palette.index(now).to_bytes(2, "little")
        materials.subtract(schematic.state_materials(was)[0])
        materials.update(schematic.state_materials(now)[0])
    out = {**build, "blocks": bytes(cells), "palette": palette}
    return {**out, "materials": dict(+materials)}


WILD = "on_the_ground"


def test_the_dome_without_its_hill_is_a_quarter_of_the_blocks():
    """The survival base dome stands on a hill saved with it. Left out by itself, only
    the base is built; what touches it or it stands on stays."""
    with open(f"{FIXTURES}/dome-base-only.build.json", encoding="utf-8") as f:
        build = json.load(f)
    fresh = schematic.convert(
        f"{FIXTURES}/survival-base-dome-26fd94ff.litematic", knowledge=PACK
    )
    assert corrected({**fresh, "name": "Survival base dome"}) == unpacked(build)
    assert build["ground"] == 14
    schem = schematic.from_build_json(build)
    with open(f"{FIXTURES}/dome-base.build.json", encoding="utf-8") as f:
        whole = schematic.from_build_json(json.load(f))
    used = Counter(schem.palette[i] for i in schem.cells)
    # some of them are soil that a tree is to grow on
    assert sum(n for s, n in used.items() if s not in (AIR, terrain.VOID)) == 205653
    assert schem.data == whole.data
    # the hill's own animals stay with the hill: the greenhouse's bees and the like come
    alive = Counter(e["type"] for e in schem.entities if e.get("alive"))
    assert alive == {
        "minecraft:bee": 9,
        "minecraft:sheep": 1,
        "minecraft:snow_golem": 2,
    }
    wild = {f["state"]: f["count"] for f in build["flags"] if f["reason"] == WILD}
    assert wild["minecraft:chicken"] == 15 and sum(wild.values()) == 31
    ours, all_of_it = (
        [e for e in s.entities if not e.get("alive")] for s in (schem, whole)
    )
    assert ours == all_of_it
    for left, was in zip(schem.cells, whole.cells, strict=True):
        assert schem.palette[left] in (whole.palette[was], terrain.VOID)


FIXTURES = "tests/fixtures/schematics"


def test_bare_copper_is_waxed_so_that_it_stays_as_drawn():
    """Copper without wax turns darker by itself. Marc's rule: it is to look as in the
    schematic. Fully oxidized copper cannot change any more and stays bare."""
    blocks = json.loads(Path(PACK, "blocks.json").read_text("utf-8"))["blocks"]
    palette = (
        AIR,
        "minecraft:lightning_rod[facing=west,powered=false]",
        "minecraft:waxed_lightning_rod[facing=west,powered=false]",
        "minecraft:exposed_copper",
        "minecraft:oxidized_copper",
        "minecraft:copper_ore",
        "minecraft:stone",
    )
    drawn = schematic.Schematic(
        name="copper",
        source="",
        data_version=None,
        size=(7, 1, 1),
        palette=palette,
        cells=(1, 2, 3, 4, 5, 6, 0),
    )
    out, waxed = schematic.wax_copper(drawn, blocks)
    assert [out.palette[i] for i in out.cells] == [
        palette[2],
        palette[2],
        "minecraft:waxed_exposed_copper",
        *palette[4:],
        AIR,
    ]
    assert len(set(out.palette)) == len(out.palette) and out.palette[0] == AIR
    assert waxed == {
        "minecraft:exposed_copper": "minecraft:waxed_exposed_copper",
        "minecraft:lightning_rod": "minecraft:waxed_lightning_rod",
    }
    same, none = schematic.wax_copper(
        replace(drawn, cells=(0, 2, 4, 5, 6, 0, 0)), blocks
    )
    assert none == {} and same.cells == (0, 2, 4, 5, 6, 0, 0)


def test_the_tower_has_its_lightning_rods_waxed():
    with open(f"{FIXTURES}/tower-large.build.json", encoding="utf-8") as f:
        build = json.load(f)
    rod = "minecraft:lightning_rod"
    assert build["waxed"] == {rod: "minecraft:waxed_lightning_rod"}
    assert build["materials"]["minecraft:waxed_lightning_rod"] == 57
    assert rod not in build["materials"]
    assert not any(state.startswith(rod) for state in build["palette"])


HOUSE_BUILD = "tests/fixtures/schematics/house-large.build.json"
HOUSE_SWAPS = {
    "minecraft:mossy_cobblestone": "minecraft:cobblestone",
    "minecraft:mossy_stone_bricks": "minecraft:stone_bricks",
}


def test_the_large_house_is_its_litematic_with_the_woods_swapped():
    """Spruce is built as birch and mossy stone as plain; everything else, down to
    the books, the item frame and the paintings, is as drawn."""
    with open(HOUSE_BUILD, encoding="utf-8") as f:
        build = json.load(f)

    def swapped(state):
        name, bracket, props = state.partition("[")
        name = HOUSE_SWAPS.get(name, name).replace("spruce", "birch")
        return name + bracket + props

    drawn = schematic.from_build_json(schematic.convert(HOUSE, knowledge=PACK))
    built = schematic.from_build_json(build)
    assert [built.palette[i] for i in built.cells] == [
        swapped(drawn.palette[i]) for i in drawn.cells
    ]
    assert built.data == drawn.data
    assert built.entities == drawn.entities
    kinds = Counter(e["type"] for e in build["entities"])
    assert kinds == {"minecraft:item_frame": 1, "minecraft:painting": 4}
    for item, count in {"item_frame": 1, "painting": 4, "beef": 1}.items():
        assert build["materials"][f"minecraft:{item}"] == count


MANSION = "tests/fixtures/schematics/large-mansion-estate-3d0eda02.litematic"
MANSION_BUILD = "tests/fixtures/schematics/mansion-large.build.json"
PACK = "knowledge/26.4.1-100311144da6"


def test_real_mansion_is_its_litematic_as_is():
    """The build file is the litematic converted as it is, nothing swapped: water and
    infested bricks stay. Only the name was set by hand."""
    with open(MANSION_BUILD, encoding="utf-8") as f:
        build = json.load(f)
    fresh = schematic.convert(MANSION, knowledge=PACK)
    assert build["name"] == "Large mansion estate"
    assert unpacked({**fresh, "name": build["name"]}) == unpacked(build)

    schem = schematic.from_build_json(build)
    total = nbt.load(MANSION)["Metadata"]["TotalBlocks"]
    assert list(schem.size) == [169, 40, 142]
    used = Counter(schem.palette[i] for i in schem.cells)
    assert sum(n for state, n in used.items() if state != AIR) == total == 81985
    assert (
        used["minecraft:water[level=0]"]
        == build["materials"]["minecraft:water_bucket"]
        == 499
    )
    assert build["materials"]["minecraft:infested_stone_bricks"] == 3
    assert build["flags"] == []


@pytest.mark.parametrize(
    ("source", "build_file", "name", "size", "blocks", "sources", "chains"),
    [
        (
            "survival-base-dome-26fd94ff",
            "dome-base",
            "Survival base dome",
            [240, 65, 240],
            844297,
            10503,
            71,
        ),
        (
            "avengers-tower-5f824946",
            "tower-large",
            "Avengers tower",
            [157, 273, 87],
            337464,
            0,
            126,
        ),
    ],
)
def test_real_big_builds_are_their_litematics_with_ids_upgraded(
    source, build_file, name, size, blocks, sources, chains
):
    """Saved in 1.21.5 (DataVersion 4325): converted as they are, but for the one id
    the game renamed since (chain, now iron_chain). Only the name was set by hand,
    and the faults of the base."""
    litematic = f"tests/fixtures/schematics/{source}.litematic"
    with open(
        f"tests/fixtures/schematics/{build_file}.build.json", encoding="utf-8"
    ) as f:
        build = json.load(f)
    fresh = schematic.convert(litematic, knowledge=PACK, ground="keep")
    assert build["name"] == name
    ours = corrected if build_file == "dome-base" else unpacked
    assert ours({**fresh, "name": name}) == unpacked(build)

    schem = schematic.from_build_json(build)
    assert list(schem.size) == size
    used = Counter(schem.palette[i] for i in schem.cells)
    total = nbt.load(litematic)["Metadata"]["TotalBlocks"]
    assert total == blocks
    # the base has a repeater and its support that the litematic lacks
    added = 2 if build_file == "dome-base" else 0
    assert sum(n for s, n in used.items() if s != AIR) == blocks + added
    assert build["data_version"] == 4325
    assert build["renamed"] == {"minecraft:chain": "minecraft:iron_chain"}
    stored = Counter()
    for data in schem.data.values():
        stored.update(data_materials(data))
    for entity in schem.entities:
        stored.update(entity_materials(entity))
    placed = Counter(build["materials"]) - stored
    assert placed["minecraft:iron_chain"] == chains
    assert used["minecraft:water[level=0]"] == sources
    assert placed["minecraft:water_bucket"] == sources
    assert not any(f["reason"] == "unknown_block" for f in build["flags"])


def test_potted_plant_counts_pot_and_plant():
    assert mat("minecraft:potted_azalea_bush")[0] == {
        "minecraft:flower_pot": 1,
        "minecraft:azalea": 1,
    }


def oak(tmp_path):
    """A litematic with one oak as the game grows it, on dirt."""
    states = [(AIR, None), ("minecraft:dirt", None), ("minecraft:oak_log", None)]
    states.append(("minecraft:oak_leaves", {"persistent": "false"}))
    grid = []
    for y in range(8):
        for z in range(5):
            for x in range(5):
                ring = max(abs(x - 2), abs(z - 2))
                leaf = ring <= (2 if y < 5 else 1) and 3 <= y <= 6
                trunk = ring == 0 and 1 <= y <= 5
                grid.append(1 if y == 0 else 2 if trunk else 3 if leaf else 0)
    return write_litematic(
        tmp_path / "oak.litematic", {"r": region((0, 0, 0), (5, 8, 5), states, grid)}
    )


def test_a_tree_is_billed_as_a_sapling_and_bone_meal(tmp_path):
    built = schematic.convert(oak(tmp_path))
    assert built["materials"] == {
        "minecraft:dirt": 25,
        "minecraft:bone_meal": 6,
        "minecraft:oak_sapling": 1,
    }
    (tree,) = built["trees"]
    assert (tree["cell"], tree["kind"]) == (25 + 12, "oak")
    # the blocks stay as they are drawn: the creative builder copies them
    schem = schematic.from_build_json(built)
    assert schem.state_at(2, 1, 2) == "minecraft:oak_log"
    assert schem.trees == (tree,)


def test_trees_as_drawn(tmp_path):
    built = schematic.convert(oak(tmp_path), trees="drawn")
    assert "trees" not in built
    assert built["materials"]["minecraft:oak_log"] == 5
    with pytest.raises(ValueError, match="grown, drawn"):
        schematic.convert(oak(tmp_path), trees="roughly")


def test_what_is_lit_asks_for_flint_and_steel(tmp_path):
    lit = {"candles": "2", "lit": "true", "waterlogged": "false"}
    states = [(AIR, None), ("minecraft:candle", lit), ("minecraft:nether_portal", None)]
    states.append(("minecraft:campfire", {"lit": "true"}))

    def bill(*cells):
        grid = {"r": region((0, 0, 0), (len(cells), 1, 1), states, cells)}
        path = write_litematic(tmp_path / "f.litematic", grid)
        return schematic.convert(path)["materials"]

    flint = {"minecraft:flint_and_steel": 1}
    assert bill(1, 0) == {"minecraft:candle": 2} | flint
    assert bill(2, 2) == flint
    assert bill(2, *[2] * 64) == {"minecraft:flint_and_steel": 2}
    assert bill(3, 0) == {"minecraft:campfire": 1}
