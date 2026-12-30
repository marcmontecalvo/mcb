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
