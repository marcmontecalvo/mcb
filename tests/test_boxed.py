import json
from types import SimpleNamespace

from mclab import boxed

KNOWLEDGE = SimpleNamespace(
    items={"minecraft:oak_sign": {"stack": 16}, "minecraft:water_bucket": {"stack": 1}},
    blocks={},
)


def contents(row):
    item, _, data = row["item"].partition("{")
    assert (item, row["count"]) == (boxed.BOX, 1)
    return json.loads("{" + data)["minecraft:container"]


def test_every_item_is_in_some_box_in_stacks_of_its_own_size():
    items = {"minecraft:stone": 64 * 30 + 5, "minecraft:oak_sign": 20}
    rows = boxed.boxes(items, KNOWLEDGE)
    assert [len(contents(r)) for r in rows] == [27, 6]
    got = {}
    for row in rows:
        slots = contents(row)
        assert [s["slot"] for s in slots] == list(range(len(slots)))
        for s in slots:
            got.setdefault(s["item"]["id"], []).append(s["item"]["count"])
    assert {k: sum(v) for k, v in got.items()} == items
    assert max(got["minecraft:oak_sign"]) == 16


def test_an_item_with_data_lies_in_its_box_with_its_data_beside_its_id():
    (row,) = boxed.boxes(
        {'minecraft:potion{"minecraft:custom_name":"UP"}': 1}, KNOWLEDGE
    )
    assert contents(row)[0]["item"] == {
        "components": {"minecraft:custom_name": "UP"},
        "count": 1,
        "id": "minecraft:potion",
    }


def test_the_bill_has_the_plan_with_some_over_a_few_buckets_and_the_extras():
    build = {
        "materials": {
            "minecraft:stone": 10,
            "minecraft:oak_leaves": 200,
            "minecraft:water_bucket": 499,
        }
    }
    got = boxed.bill(build, KNOWLEDGE, {"minecraft:dirt": 64})
    assert got == {
        "minecraft:stone": 12,
        "minecraft:oak_leaves": 210,
        "minecraft:water_bucket": boxed.BUCKETS,
        "minecraft:dirt": 64,
    }


def test_the_boxes_are_dealt_out_evenly():
    dealt = boxed.shared([{"n": n} for n in range(7)], 3)
    assert [len(d) for d in dealt] == [3, 2, 2]
    assert sorted(r["n"] for d in dealt for r in d) == list(range(7))


def test_a_bot_is_handed_no_more_boxes_at_once_than_its_bag_holds():
    rows = [{"item": f"box {i}", "count": 1} for i in range(42)]
    first, second = boxed.batches(rows, 24)
    assert len(first) == 24 and first + second == rows
    assert boxed.batches(rows[:5], 24) == [rows[:5]]
    assert boxed.batches([], 24) == [[]]
    long = [{"item": "x" * 400, "count": 1}] * 5
    assert [len(b) for b in boxed.batches(long, 24, most=900)] == [2, 2, 1]


def test_the_crew_starts_on_all_four_sides_of_a_site():
    spots = boxed.round_the_site((100, 200), (339, 439), 10)
    assert len({tuple(s) for s in spots}) == 10
    west = [s for s in spots if s[0] < 100]
    east = [s for s in spots if s[0] > 339]
    north = [s for s in spots if s[1] < 200]
    south = [s for s in spots if s[1] > 439]
    assert sorted(map(len, (west, east, north, south))) == [2, 2, 3, 3]
    assert all(200 < z < 439 for _, z in west + east)
    assert all(100 < x < 339 for x, _ in north + south)


def test_a_box_of_supplies_is_no_box_of_the_drawing():
    stack = {"item": {"count": 64, "id": "minecraft:stone"}, "slot": 0}
    data = json.dumps({"minecraft:container": [stack]}, separators=(",", ":"))
    drawn = f"minecraft:shulker_box{data}"
    (box,) = boxed.boxes({"minecraft:stone": 64}, KNOWLEDGE)
    assert box["item"] != drawn
    assert '"minecraft:custom_name":"Supplies"' in box["item"]


def test_a_large_build_has_food_to_its_end():
    small = {"materials": {"minecraft:stone": 900}}
    large = {"materials": {"minecraft:stone": 200_000}}
    assert boxed.bill(small, KNOWLEDGE)[boxed.FOOD] == 256
    assert boxed.bill(large, KNOWLEDGE)[boxed.FOOD] > 4000
