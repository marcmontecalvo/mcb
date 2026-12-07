# ruff: noqa: E501
"""Underground kit (gather_kit): runs 20261113T174328610209Z and 20261113T175858389732Z."""

from collections import Counter

from mclab.gather_options import GatherOptions
from mclab.gather_plan import Craft, Gather, PlaceStation, Smelt, plan
from mclab.knowledge import load_vanilla_pack

K = load_vanilla_pack()
M = "minecraft:"
IRON, COAL = M + "iron_ore", M + "coal_ore"
HELD = {M + "wooden_pickaxe": 1, M + "stone_pickaxe": 1, M + "crafting_table": 1}


def crafts(r):
    c = Counter()
    for t in r.tasks:
        if isinstance(t, Craft):
            c[t.result.removeprefix(M)] += t.times
    return c


def test_plan_carries_spares_table_and_logs_before_ore():
    r = plan({M + "raw_iron": 3}, HELD, K, {}, kit=GatherOptions())
    c = crafts(r)
    assert c["stone_pickaxe"] == 2  # 1 held + 2 = 3 spares
    assert (
        sum(t.count for t in r.tasks if isinstance(t, Gather) and "log" in t.block)
        >= 16
    )
    ore = next(
        i for i, t in enumerate(r.tasks) if isinstance(t, Gather) and t.block == IRON
    )
    assert all(i < ore for i, t in enumerate(r.tasks) if isinstance(t, Craft))
    assert not plan({M + "raw_iron": 3}, HELD, K, {}).tasks == r.tasks  # opt-in


def test_raw_iron_goal_keeps_stone_tools_and_never_smelts():
    r = plan({M + "raw_iron": 3}, HELD, K, {}, kit=GatherOptions())
    assert not any(isinstance(t, Smelt) for t in r.tasks)
    assert not {"iron_pickaxe", "furnace", "iron_ingot"} & set(crafts(r))
    assert not any(isinstance(t, PlaceStation) and "furnace" in t.kind for t in r.tasks)
    r = plan({M + "iron_pickaxe": 1}, HELD, K, {}, kit=GatherOptions())
    assert crafts(r)["iron_pickaxe"] == 1  # the pickaxe goal does smelt


def test_kit_gathers_and_crafts_all_come_before_the_first_ore():
    r = plan({M + "raw_iron": 3}, {}, K, {}, kit=GatherOptions())
    ore = next(
        i for i, t in enumerate(r.tasks) if isinstance(t, Gather) and t.block == IRON
    )
    later = [
        t
        for t in r.tasks[ore:]
        if isinstance(t, Craft) or (isinstance(t, Gather) and t.block != IRON)
    ]
    assert not later, later
