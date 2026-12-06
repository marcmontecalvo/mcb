"""The ``--supply`` stock of a build run: the whole house, ready to build.

The chests beside the start hold the house's blocks and, on top of them, whatever
the mod's gather planner would still take from the world to craft the blocks the
bot must make itself (the coal consumers). The run then withdraws, crafts and
builds without searching for a block, so it measures the build, not the gathering.
"""

from collections import Counter
from collections.abc import Callable

from mclab.companion_jobs import materials_of

# the blocks a coal form pays for: never given, always crafted
COAL_CONSUMERS = ("minecraft:lantern", "minecraft:campfire")
# each form covers the large house's coal bill (25) with a margin: a bin that runs
# short would send the bot off smelting logs for charcoal instead of building
COAL_FORMS = {
    "item": {"minecraft:coal": 32},
    "block": {"minecraft:coal_block": 4},  # unwrapped by a craft, not by mining
    # one furnace queue, and the logs that fire it
    "ore": {"minecraft:coal_ore": 32, "minecraft:birch_log": 48},
}
SUPPLY_ROUNDS = 8
SUPPLY_MARGIN = 4  # slack per raw item, so a batch margin never means a search
SUPPLY_FOOD = {"minecraft:cooked_beef": 32}  # in the chests; the body eats on the job
WORLD_STEPS = ("Gather", "Hunt", "Shear")  # the plan steps that take from the world
# two spare shovels: one iron shovel (250 uses) wore out in site prep and the rest
# was dug by hand at 2.3x the time (run 20261110T171038); the body picks the best
# tool held, so a spare takes over with no new code
SUPPLY_TOOLS = ("pickaxe", "axe", "shovel", "shovel", "shovel", "hoe")

GatherPlan = Callable[[dict[str, int], dict[str, int]], dict]


def supply_tool_stacks() -> list[dict]:
    """What a --supply bot is kitted with: iron tools, one stack each."""
    return [{"item": f"minecraft:iron_{t}", "count": 1} for t in SUPPLY_TOOLS]


def supply_contents(
    build: dict, knowledge, coal: str, gather_plan: GatherPlan
) -> dict[str, int]:
    """What the bins must hold for the run to build without searching: the house's
    blocks (except the coal consumers, crafted from the chosen ``coal`` form) and,
    on top of them, whatever the planner would still take from the world to craft
    those consumers - round after round, until it asks for nothing out there.
    The house's blocks are kept out of the planner's stock, so no craft is counted
    on to eat one. ``gather_plan(want, stock)`` is ``jobs_client.gather_plan``
    bound to a bridge."""
    if coal not in COAL_FORMS:
        raise ValueError(f"unknown coal form {coal!r}; use one of {sorted(COAL_FORMS)}")
    targets = materials_of(build, knowledge)
    crafted = {i: n for i, n in targets.items() if i in COAL_CONSUMERS}
    stock = Counter(COAL_FORMS[coal])
    tools: Counter[str] = Counter()
    for stack in supply_tool_stacks():  # the bot holds these already
        tools[stack["item"]] += stack["count"]
    wanted: Counter[str] = Counter()
    for _ in range(SUPPLY_ROUNDS if crafted else 0):
        done = gather_plan(crafted, dict(stock + tools))
        if done["missing"]:
            raise RuntimeError(f"supply cannot cover the build: {done['missing']}")
        wanted = Counter()
        for t in done["tasks"]:
            if t["type"] in WORLD_STEPS:
                wanted[t.get("item") or t["block"]] += t.get("item_count") or t["count"]
        if not wanted:
            break
        stock.update({i: n + SUPPLY_MARGIN for i, n in wanted.items()})
    if wanted:
        raise RuntimeError(f"supply did not converge, still wanted: {sorted(wanted)}")
    house = Counter({i: n for i, n in targets.items() if i not in COAL_CONSUMERS})
    return dict(house + stock + Counter(SUPPLY_FOOD))
