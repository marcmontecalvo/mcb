"""Gathering planner: cheapest item tree from a knowledge pack to an ordered task list.

Pure symbolic code. `plan()` is stateless, so re-planning after a task finishes or
fails is just another call with the new inventory. `check_order()` replays a task
list against an inventory and reports every step that could not run.

Cost unit is "ticks of effort"; only relative sizes matter.
"""

from __future__ import annotations

import math
from collections import Counter
from collections.abc import Collection, Iterable, Mapping, Sequence
from typing import Any, NamedTuple

from mclab import companion_combat as combat
from mclab.gather_check import Replay, check_order, summarize
from mclab.gather_graph import MADE, PlanGraph
from mclab.gather_kit import kit_targets
from mclab.gather_options import GatherOptions
from mclab.gather_stock import FREE, HeldStock, Quota, held_stock
from mclab.gather_storage import add_storage
from mclab.gather_tasks import (
    DEFAULT_DURABILITY,
    TIER_RANK,
    UNKNOWN_TIER_RANK,
    Craft,
    Deposit,
    Equip,
    Gather,
    Hunt,
    Inventory,
    Missing,
    PlaceContainer,
    PlaceStation,
    PlanResult,
    Shear,
    Smelt,
    Task,
    Transform,
    Withdraw,
    container_contents,
    normalize_inventory,
)
from mclab.knowledge import Drop, Knowledge
from mclab.knowledge import Transform as TransformDef

__all__ = [
    "Craft",
    "Deposit",
    "Equip",
    "Gather",
    "Hunt",
    "Missing",
    "PlaceContainer",
    "PlaceStation",
    "PlanResult",
    "Shear",
    "Smelt",
    "Task",
    "Transform",
    "Withdraw",
    "check_order",
    "food_needed",
    "plan",
    "summarize",
]

# ---- cost model constants -------------------------------------------------
INF = math.inf
HELD_COST = 0.1  # price of an item already in the inventory (any count)
TRAVEL_TICKS_PER_BLOCK = 40.0  # walking/collecting overhead per block mined
SEARCH_TICKS = {"tree": 120.0, "surface": 240.0, "underground": 400.0, "mob": 200.0}
DEFAULT_SEARCH_TICKS = 300.0  # `where` missing or unknown
KNOWN_COST_FACTOR = 0.8  # a block type already seen nearby is cheaper to gather
SEARCH_BATCH = 8  # one search is shared by this many blocks
HUNT_TICKS = 160.0  # chase and kill one animal (bare hand)
SHEAR_TICKS = 80.0  # chase and shear one animal
WEAPON_DISCOUNT_PER_RANK = 0.1  # hunt cost factor drops by this per weapon tier rank
MIN_WEAPON_FACTOR = 0.5
CHANCE_HALF = 0.5  # drops with a lower chance get a bigger margin
MARGIN_BASE = 0.5  # margin for chance p < 0.5 is max(2, ceil(MARGIN_BASE / p))
MAX_MARGIN = 10
FOOD_TICKS_PER_POINT = 80  # about 1 hunger point per 80 ticks of work and sprinting
FOOD_FLOOR = 6  # sprinting stops at 6 food points; plan to stay above it
WEAPON_KINDS = ("sword", "axe")
CHEST = "minecraft:chest"
HUNT_CATEGORIES = frozenset({"creature", "water_creature", "ambient"})
MINE_TICKS_FACTOR = 30.0  # vanilla: ticks = hardness * 30 / tool speed (right tool)
CRAFT_OVERHEAD = 10.0  # per craft/smelt operation
TRANSFORM_OVERHEAD = 60.0  # place the block, use the tool on it, break it again
PLACE_STATION_TICKS = 20.0
STATION_AMORTIZE = 16.0  # a station's cost is shared by this many crafts
SMELT_WAIT_FACTOR = (
    0.25  # fraction of cook_ticks that is not overlapped with other work
)
SMELT_BATCH = 8  # items smelted per fuel purchase when pricing fuel in the model
MAX_SOLVE_ITERATIONS = 200
EPS = 1e-9
REST = "#rest"  # key suffix of the second half of a split gather
# key suffix of what is made out of held stock, where the rest is got another way
STOCK = "#stock"
MAX_TOOL_PASSES = 8
MAX_POLICY_RANK = 3  # no diamond/netherite tools just to mine faster

DEFAULT_STATIONS = frozenset({"inventory", "crafting_table", "furnace"})
# Oak is the default wood and plain sand the default sand (red sand is badlands
# only): a slight discount so that ties resolve to them.
DEFAULT_PREFER = {"minecraft:oak_log": 0.9, "minecraft:sand": 0.9}
GATHER_TOOL_KINDS = frozenset({"pickaxe", "axe", "shovel", "hoe", "shears"})
GROUP_RANK = {"gather": 0, "inventory": 1, "crafting_table": 2, "furnace": 3}
# Fuels the planner will buy; anything else (tools, chests) is never burnt.
FUEL_TAGS = ("#minecraft:planks", "#minecraft:logs_that_burn")
FUEL_ITEMS = frozenset({"minecraft:coal", "minecraft:stick"})
HELD_FUEL_ITEMS = FUEL_ITEMS | {
    "minecraft:charcoal",
    "minecraft:coal_block",
    "minecraft:blaze_rod",
}
MOB_DROPS = frozenset(
    "minecraft:" + n
    for n in (
        "leather string feather bone gunpowder slime_ball ender_pearl blaze_rod "
        "spider_eye rotten_flesh ink_sac rabbit_hide phantom_membrane"
    ).split()
)


# ---- model ----------------------------------------------------------------
class _Tool(NamedTuple):
    item: str
    kind: str
    rank: int
    speed: float
    dur: int


class _Gat(NamedTuple):
    block: str
    rank: int
    yield_: float
    hardness: float
    kind: str | None
    search: float
    need_tool: bool = False  # the drop appears only with a tool (shears on vines)
    known: bool = False  # seen nearby (known_blocks)
    margin: int = 0  # spare blocks for chance/range drops (G4)


class _Mob(NamedTuple):
    entity: str
    item: str
    yield_: float  # expected items per animal (killed, or per shear)
    margin: int
    kind: str  # "hunt" | "shear"
    tool_kind: str | None  # shears for "shear"
    search: float
    known: bool


def margin_for(d: Drop) -> int:
    """Spare blocks (or animals) to plan for a drop that is not certain (G4)."""
    if d.chance >= 1 and d.min == d.max:
        return 0
    if d.chance >= CHANCE_HALF:
        return 1
    return min(MAX_MARGIN, max(2, math.ceil(MARGIN_BASE / d.chance - EPS)))


class _Rec(NamedTuple):
    id: str
    ing: tuple[tuple[tuple[str, ...], int], ...]
    result: str
    out: int
    station: str
    cook: int | None  # not None: a smelting-like recipe


# ("gather", _Gat) | ("craft", _Rec) | ("smelt", _Rec, fuel) | ("transform", def, tool)
Option = tuple


class _Model:
    def __init__(
        self,
        k: Knowledge,
        inventory: Mapping[str, int],
        wear: Mapping[str, list[int]],
        stations: Mapping[str, object],
        executable: Collection[str],
        known_blocks: Collection[str],
        prefer: Mapping[str, float],
        stock: HeldStock = FREE,
    ) -> None:
        self.k = k
        self.inv = {i: n for i, n in inventory.items() if n > 0}
        self.wear = wear
        self.stock = stock
        self.known = {s for s, where in stations.items() if where}
        self.executable = frozenset(executable)
        self.prefer = prefer
        self.known_blocks = frozenset(known_blocks)
        self.flex: frozenset[str] = frozenset()  # kit items: any stand-in will do
        # group targets: the member planned -> every member (any log for "wood")
        self.groups: dict[str, frozenset[str]] = {}
        self.rank_of = {
            n: i for i, n in enumerate(t for t in k.drop_tiers if t != "silk_touch")
        }
        self.tools = self._index_tools()
        self.tool_by_item = {t.item: t for ts in self.tools.values() for t in ts}
        sourced = set(k.sources) | self.known_blocks
        self.gathers = self._index_gathers(sourced)
        self.mob_srcs = self._index_mobs(sourced)
        self.weapon, self.weapon_factor = self._find_weapon()
        self.notes: dict[str, list[str]] = {}
        self.recs = self._index_recipes()
        self.transforms = self._index_transforms()
        self.fuels = self._index_fuels()
        self.producible = sorted(
            set(self.gathers)
            | set(self.recs)
            | set(self.transforms)
            | set(self.mob_srcs)
        )
        self.cost, self.best = self._solve(held=True)
        self.cost_n, self.best_n = self._solve(held=False)

    def reserve(self, stock: HeldStock) -> None:
        """Re-prices what is held for other wants (see `gather_stock`)."""
        self.stock = stock
        self.cost, self.best = self._solve(held=True)

    # held stock
    def free(self, item: str) -> int:
        """How many of the held `item` no want keeps."""
        return self.inv.get(item, 0) - self.stock.kept.get(item, 0)

    def takes_free(self, rec: _Rec) -> bool:
        """Whether a craft of `rec` can take a whole slot, or more, from what is
        free."""
        return any(self.free(self.pick(opts, self.cost)) > 0 for opts, _ in rec.ing)

    def from_stock(self, item: str) -> list[Option]:
        """The recipes of `item` that one craft's worth of free stock can start,
        cheapest first. Equipment is not material: a tool or armour held is never
        smelted down because the arithmetic says it is cheap."""

        def stocked(opts: tuple[str, ...], count: int) -> bool:
            chosen = self.pick(opts, self.cost)
            durable = self.k.items.get(chosen, {}).get("durability")
            return self.free(chosen) >= count and not durable

        found = [
            quote
            for rec in self.recs.get(item, ())
            if any(stocked(opts, count) for opts, count in rec.ing)
            and (quote := self.quote(rec, self.cost)) is not None
        ]
        return [option for _, option in sorted(found, key=lambda q: q[0])]

    # indexing
    def tier_name(self, rank: int) -> str:
        return next((n for n, r in self.rank_of.items() if r == rank), str(rank))

    def tier_rank(self, tier: str) -> int:
        return TIER_RANK.get(tier, self.rank_of.get(tier, UNKNOWN_TIER_RANK))

    def held_uses(self, tool: _Tool) -> int:
        """Remaining uses of the held pieces of `tool` (wear is known per piece)."""
        if tool.item in self.wear:
            return sum(self.wear[tool.item])
        return self.inv.get(tool.item, 0) * tool.dur

    def _find_weapon(self) -> tuple[str | None, float]:
        """The hunt weapon by the animal rule (``companion_combat.hunt_weapon``: the
        bow with arrows, else the quickest kill the weapon survives); a swung
        weapon's tier sets the cost discount."""
        best = combat.hunt_weapon(None, self.inv, self.wear)
        if best is None:
            return None, 1.0
        tool = self.k.items.get(best.item, {}).get("tool") or {}
        if tool.get("kind") not in WEAPON_KINDS:
            return best.item, 1.0
        rank = self.tier_rank(tool.get("tier", ""))
        return best.item, max(MIN_WEAPON_FACTOR, 1 - WEAPON_DISCOUNT_PER_RANK * rank)

    def _index_mobs(self, sourced: set[str]) -> dict[str, list[_Mob]]:
        out: dict[str, list[_Mob]] = {}
        for entity, info in self.k.mobs.items():
            if entity not in sourced or not info.get("passive"):
                continue
            if info.get("category") not in HUNT_CATEGORIES:
                continue
            search = SEARCH_TICKS["mob"]
            known = entity in self.known_blocks
            for d in self.k.mob_drops(entity):
                if d.expected > 0:
                    mob = _Mob(
                        entity,
                        d.item,
                        d.expected,
                        margin_for(d),
                        "hunt",
                        None,
                        search,
                        known,
                    )
                    out.setdefault(d.item, []).append(mob)
            for inter in info.get("interactions") or ():
                tool = self.k.items.get(inter.get("item"), {}).get("tool")
                gives = inter.get("gives")
                if not gives or not tool or tool["kind"] not in GATHER_TOOL_KINDS:
                    continue
                d = Drop(
                    gives,
                    inter.get("min", 1),
                    inter.get("max", 1),
                    inter.get("chance", 1.0),
                )
                if d.expected > 0:
                    mob = _Mob(
                        entity,
                        gives,
                        d.expected,
                        margin_for(d),
                        "shear",
                        tool["kind"],
                        search,
                        known,
                    )
                    out.setdefault(gives, []).append(mob)
        return out

    def _index_tools(self) -> dict[str, list[_Tool]]:
        out: dict[str, list[_Tool]] = {}
        for item, info in self.k.items.items():
            tool = info.get("tool")
            if not tool or tool["kind"] not in GATHER_TOOL_KINDS:
                continue
            tier = tool.get("tier", "")
            rank = self.tier_rank(tier)
            dur = int(info.get("durability") or DEFAULT_DURABILITY)
            out.setdefault(tool["kind"], []).append(
                _Tool(item, tool["kind"], rank, float(tool.get("speed", 1.0)), dur)
            )
        return out

    def _search_ticks(self, block: str) -> float:
        where = (self.k.sources.get(block) or {}).get("where")
        return SEARCH_TICKS.get(where, DEFAULT_SEARCH_TICKS)

    def _index_gathers(self, sourced: set[str]) -> dict[str, list[_Gat]]:
        out: dict[str, list[_Gat]] = {}
        for block in sorted(sourced):  # drops that appear only with a tool
            required = (self.k.sources.get(block) or {}).get("requires_tool")
            info = self.k.blocks.get(block)
            if required and info and info.get("item"):
                out.setdefault(info["item"], []).append(
                    _Gat(
                        block,
                        0,
                        1.0,
                        float(info["hardness"]),
                        required,
                        self._search_ticks(block),
                        True,
                        block in self.known_blocks,
                    )
                )
        for block in self.k.drops:
            info = self.k.blocks.get(block)
            if info is None or block not in sourced:
                continue
            if (self.k.sources.get(block) or {}).get("requires_tool"):
                continue
            mineable = info.get("mineable") or ()
            search = self._search_ticks(block)
            seen: set[str] = set()
            for tier, rank in self.rank_of.items():
                for d in self.k.drops_for(block, tier):
                    if d.item in seen or d.expected <= 0:
                        continue
                    seen.add(d.item)
                    out.setdefault(d.item, []).append(
                        _Gat(
                            block,
                            rank,
                            d.expected,
                            float(info["hardness"]),
                            mineable[0] if mineable else None,
                            search,
                            False,
                            block in self.known_blocks,
                            margin_for(d),
                        )
                    )
        return out

    def _index_recipes(self) -> dict[str, list[_Rec]]:
        out: dict[str, list[_Rec]] = {}
        for r in self.k.recipes:
            if r.result_item is None:
                continue
            if r.station is None:
                self.notes.setdefault(r.result_item, []).append(
                    f"needs unhandled recipe type {r.type}"
                )
                continue
            if r.station not in self.executable:
                self.notes.setdefault(r.result_item, []).append(
                    f"needs station {r.station}"
                )
                continue
            ing = tuple(
                (
                    tuple(
                        dict.fromkeys(x for o in i.options for x in self.k.expand(o))
                    ),
                    i.count,
                )
                for i in r.ingredients
            )
            out.setdefault(r.result_item, []).append(
                _Rec(r.id, ing, r.result_item, r.result_count, r.station, r.cook_ticks)
            )
        return out

    def _index_transforms(self) -> dict[str, list[TransformDef]]:
        out: dict[str, list[TransformDef]] = {}
        for t in self.k.transforms:
            if not t.in_place and t.tool in self.tools:
                out.setdefault(t.output, []).append(t)
        return out

    def _index_fuels(self) -> list[tuple[str, int]]:
        burnable = {
            i: int(v["fuel_ticks"])
            for i, v in self.k.items.items()
            if v.get("fuel_ticks") and not v.get("durability")
        }
        allowed = set(FUEL_ITEMS)
        for tag in FUEL_TAGS:
            allowed.update(self.k.item_tags.get(tag, ()))
        allowed.update(i for i in self.inv if i in HELD_FUEL_ITEMS)
        return sorted((i, t) for i, t in burnable.items() if i in allowed)

    def fuel_choices(self) -> list[tuple[str, int]]:
        """Fuels the expansion may pick: coal, sticks, free held fuels and the cheapest
        member of each fuel tag (few, so the dependency graph stays acyclic)."""
        keep = {i for i, _ in self.fuels if i in FUEL_ITEMS or self.free(i) > 0}
        for tag in FUEL_TAGS:
            members = [i for i, _ in self.fuels if i in self.k.item_tags.get(tag, ())]
            if members:
                keep.add(min(members, key=lambda i: self.cost_n.get(i, INF)))
        return [(i, t) for i, t in self.fuels if i in keep]

    # costs
    def ceiling_tool(self, kind: str, rank: int) -> _Tool | None:
        tools = [t for t in self.tools.get(kind, ()) if t.rank == rank]
        best = min(tools, key=lambda t: self.cost.get(t.item, INF), default=None)
        return best if best and self.cost.get(best.item, INF) < INF else None

    def policy_ranks(self, kind: str) -> list[int]:
        ranks = {t.rank for t in self.tools.get(kind, ())}
        return sorted(
            r for r in ranks if r <= MAX_POLICY_RANK and self.ceiling_tool(kind, r)
        )

    def candidates(
        self,
        g: _Gat,
        ceiling: _Tool | None = None,
        unmakeable: Collection[str] = (),
        cost: Mapping[str, float] | None = None,
    ) -> list[_Tool | None]:
        """Tools worth considering: bare hand, held tools, and the cheapest tool of
        exactly the tier the drop needs (a higher tier would be built from this very
        tier). Only one craftable tool, so the dependency graph stays acyclic. A
        `ceiling` tool replaces the craftable one. None of the `unmakeable` tools is
        made; those held still serve."""
        cost = self.cost if cost is None else cost
        if ceiling is not None and ceiling.item in unmakeable:
            ceiling = None
        out: list[_Tool | None] = [] if g.need_tool else ([None] if g.rank == 0 else [])
        made: list[_Tool] = []
        for t in self.tools.get(g.kind, ()) if g.kind else ():
            if self.inv.get(t.item, 0) > 0 and t.rank >= g.rank:
                out.append(t)
            elif (
                ceiling is None
                and t.item not in unmakeable
                and ((g.rank > 0 and t.rank == g.rank) or g.need_tool)
            ):
                made.append(t)
        if ceiling is not None:
            if ceiling not in out:
                out.append(ceiling)
        elif made:
            out.append(min(made, key=lambda t: cost.get(t.item, INF)))
        return out

    def material_of(self, tool: _Tool, item: str) -> int:
        """Units of `item` one craft of `tool` consumes directly."""
        for r in self.recs.get(tool.item, ()):
            if r.cook is None and (mat := sum(n for o, n in r.ing if item in o)):
                return mat
        return 0

    def pick_tool(self, kind: str, cost: Mapping[str, float]) -> _Tool | None:
        """Tool for a transform: a held one if any, else the cheapest to make."""
        best, best_c = None, INF
        for t in self.tools.get(kind, ()):
            c = HELD_COST if self.inv.get(t.item, 0) else cost.get(t.item, INF)
            if c < best_c:
                best, best_c = t, c
        return best

    @staticmethod
    def block_cost(g: _Gat, tool: _Tool | None) -> float:
        speed = tool.speed if tool and tool.kind == g.kind else 1.0
        ticks = max(1.0, g.hardness * MINE_TICKS_FACTOR / speed)
        cost = TRAVEL_TICKS_PER_BLOCK + g.search / SEARCH_BATCH + ticks
        return cost * (KNOWN_COST_FACTOR if g.known else 1.0)

    def _station_cost(self, station: str, cost: Mapping[str, float]) -> float:
        if station == "inventory" or station in self.known:
            return 0.0
        return cost.get(f"minecraft:{station}", INF) + PLACE_STATION_TICKS

    def fuel_for(
        self, rec: _Rec, cost: Mapping[str, float]
    ) -> tuple[str | None, float]:
        """Cheapest fuel and its cost per item smelted, buying whole fuel items for a
        batch of SMELT_BATCH smelts."""
        best: tuple[str | None, float] = (None, INF)
        cook = rec.cook or 200
        for item, ticks in self.fuels:
            if item == rec.result:
                continue
            units = math.ceil(cook * SMELT_BATCH / ticks - EPS)
            c = cost.get(item, INF) * units / SMELT_BATCH
            if c < best[1]:
                best = (item, c)
        return best

    def pick(self, options: tuple[str, ...], cost: Mapping[str, float]) -> str:
        return min(options, key=lambda o: cost.get(o, INF))

    def _options(
        self, item: str, cost: Mapping[str, float]
    ) -> list[tuple[float, Option]]:
        out: list[tuple[float, Option]] = []
        for g in self.gathers.get(item, ()):
            for t in self.candidates(g, cost=cost):
                tool_c = 0.0
                if t is not None and self.inv.get(t.item, 0) == 0:
                    tool_c = cost.get(t.item, INF) / t.dur
                out.append(((self.block_cost(g, t) + tool_c) / g.yield_, ("gather", g)))
        for mob in self.mob_srcs.get(item, ()):
            known = KNOWN_COST_FACTOR if mob.known else 1.0
            ticks = (
                HUNT_TICKS * self.weapon_factor if mob.kind == "hunt" else SHEAR_TICKS
            )
            c = ticks + mob.search / SEARCH_BATCH
            if mob.kind == "shear":
                tool = self.pick_tool(mob.tool_kind or "", cost)
                if tool is None:
                    continue
                held = self.inv.get(tool.item, 0)
                c += 0.0 if held else cost.get(tool.item, INF) / tool.dur
                out.append((c * known / mob.yield_, ("shear", mob, tool.item)))
            else:
                out.append((c * known / mob.yield_, ("hunt", mob)))
        for tr in self.transforms.get(item, ()):
            tool = self.pick_tool(tr.tool, cost)
            if tool is not None:
                tool_c = 0.0 if self.inv.get(tool.item, 0) else cost.get(tool.item, INF)
                c = cost.get(tr.input, INF) + TRANSFORM_OVERHEAD + tool_c / tool.dur
                out.append((c / tr.count, ("transform", tr, tool.item)))
        for r in self.recs.get(item, ()):
            if (quote := self.quote(r, cost)) is not None:
                out.append(quote)
        scale = self.prefer.get(item, 1.0)
        return [(c * scale, o) for c, o in out if c < INF]

    def quote(self, r: _Rec, cost: Mapping[str, float]) -> tuple[float, Option] | None:
        """What one of its result costs by recipe `r`, or None when it cannot be
        made."""
        total = sum(
            (min((cost.get(o, INF) for o in opts), default=INF)) * n
            for opts, n in r.ing
        )
        fuel: str | None = None
        if r.cook is not None:
            fuel, fuel_c = self.fuel_for(r, cost)
            if fuel is None:
                return None
            total += fuel_c + r.cook * SMELT_WAIT_FACTOR
        total += CRAFT_OVERHEAD
        c = total / r.out + self._station_cost(r.station, cost) / STATION_AMORTIZE
        if not c < INF:
            return None
        return c, ("smelt", r, fuel) if r.cook is not None else ("craft", r)

    def _solve(self, *, held: bool) -> tuple[dict[str, float], dict[str, Option]]:
        cost: dict[str, float] = (
            {i: HELD_COST for i in self.inv if self.free(i) > 0} if held else {}
        )
        for _ in range(MAX_SOLVE_ITERATIONS):  # Bellman-Ford style relaxation
            changed = False
            for item in self.producible:
                opts = self._options(item, cost)
                if (
                    opts
                    and (c := min(opts, key=lambda x: x[0])[0])
                    < cost.get(item, INF) - EPS
                ):
                    cost[item] = c
                    changed = True
            if not changed:
                break
        best: dict[str, Option] = {}
        for item in self.producible:
            opts = self._options(item, cost)
            if opts:
                best[item] = min(opts, key=lambda x: x[0])[1]
        return cost, best

    # explanation of failures
    @staticmethod
    def _is_mob_drop(item: str) -> bool:
        return item in MOB_DROPS or item.endswith("_wool")

    def reason(self, item: str, seen: frozenset[str] = frozenset()) -> str:
        if item not in self.k.items:
            return "unknown item"
        if item in seen:
            return "no source"
        seen = seen | {item}
        found = [
            f"needs tier {self.tier_name(g.rank)}" for g in self.gathers.get(item, ())
        ]
        found += self.notes.get(item, ())
        for r in self.recs.get(item, ()):
            for opts, _ in r.ing:
                if all(self.cost.get(o, INF) == INF for o in opts):
                    found.append(self.reason(opts[0], seen) if opts else "no source")
            if (
                r.station not in ("inventory",)
                and self.cost.get(f"minecraft:{r.station}", INF) == INF
            ):
                found.append(self.reason(f"minecraft:{r.station}", seen))
        if not found and self._is_mob_drop(item):
            return "needs mob drop"
        order = ("needs mob drop", "needs tier", "needs unhandled", "needs station")
        return min(
            found or ["no source"],
            key=lambda s: next(
                (i for i, p in enumerate(order) if s.startswith(p)), len(order)
            ),
        )


# ---- expansion ------------------------------------------------------------
def _group(task: Task) -> str:
    if isinstance(task, Craft | Smelt):
        return task.station
    return "gather"


class _Expander:
    """Walks the items consumers-first, summing demand and emitting each item's tasks.
    Items are expanded once, so a shared ingredient is crafted once for all users."""

    def __init__(
        self,
        m: _Model,
        graph: PlanGraph,
        targets: Mapping[str, int],
        tool_make: Mapping[str, int] | None = None,
    ) -> None:
        self.m = m
        self.graph = graph
        self.need: dict[str, int] = {i: n for i, n in targets.items() if n > 0}
        self.tool_make = dict(tool_make or {})
        self.targets = frozenset(self.need)
        self.have = dict(m.inv)
        for item, n in m.stock.aside.items():
            self.have[item] = self.have.get(item, 0) - n
        # A required tool count is NEW copies: the copies held are already counted in
        # their uses left, and must not also be taken against it, whichever way the
        # tool's cycle with its own material is cut. A tool also asked for needs them
        # on top of the copies held, which count toward what was asked, not the work.
        for tool, n in self.tool_make.items():
            if tool in self.targets:
                self.need[tool] = max(self.need[tool], m.inv.get(tool, 0) + n)
            else:
                self.need[tool] = n
                self.have[tool] = 0
        self.expanded: set[str] = set()  # items whose turn has come
        # the items something had to be got of, past what is held of them (ordered)
        self.demanded: dict[str, None] = {}
        # ingredient -> stand-ins; a group target starts with its members
        self.alts: dict[str, set[str]] = {r: set(g) for r, g in m.groups.items()}
        self.uses: Counter[str] = Counter()
        self.tasks: dict[str, list[Task]] = {}
        self.deps: dict[str, set[str]] = {}
        self.missing: list[Missing] = []
        self.stations: set[str] = set()
        self.surplus: Counter[str] = Counter()
        self.total = 0.0  # estimated ticks of work in the plan

    def run(self) -> None:
        for item in self.graph.consumers_first(list(self.need)):
            n = self.need.get(item, 0)
            take = min(self.have.get(item, 0), n)
            self.have[item] = self.have.get(item, 0) - take
            self.expanded.add(item)
            n -= take
            if n <= 0:
                continue
            self.demanded[item] = None
            draws = self._draws(item, n)
            rest = n - sum(covers for _, covers in draws)
            if draws:
                self._draw(item, draws, item if rest == 0 else item + STOCK)
                if rest == 0:
                    continue
            opt = self.graph.selected.get(item)
            if opt is None:
                self.missing.append(Missing(item, self.m.reason(item)))
                continue
            d = self.deps.setdefault(item, set())
            getattr(self, "_" + opt[0])(item, rest, opt, d)

    # draws on free stock
    def undrawn(self, item: str) -> list[Option]:
        """The ways to make `item` out of free stock that this expansion neither
        draws on nor gets it by."""
        chosen = self.graph.selected.get(item)
        used = [d[1] for d in self.graph.draws(item)]
        if chosen is not None and chosen[0] in MADE:
            used.append(chosen[1])
        return [o for o in self.m.from_stock(item) if o[1] not in used]

    def _draws(self, item: str, n: int) -> list[tuple[Option, int]]:
        """The draws that go toward `n` of the item, each as far as the stock it takes
        lasts: (the option, how many of the item it covers)."""
        out: list[tuple[Option, int]] = []
        taken: Counter[str] = Counter()
        left = n
        for opt in self.graph.draws(item):
            rec: _Rec = opt[1]
            per_craft: Counter[str] = Counter()
            for opts, count in rec.ing:
                chosen = self.m.pick(opts, self.m.cost)
                if self.m.free(chosen) > 0:
                    per_craft[chosen] += count
            if not per_craft:
                continue
            times = min(
                math.ceil(left / rec.out - EPS),
                *((self._available(i) - taken[i]) // c for i, c in per_craft.items()),
            )
            if times <= 0:
                continue
            for i, c in per_craft.items():
                taken[i] += c * times
            covers = min(left, times * rec.out)
            out.append((opt, covers))
            left -= covers
        return out

    def _draw(self, item: str, draws: list[tuple[Option, int]], key: str) -> None:
        d = self.deps.setdefault(key, set())
        self.tasks[key] = [self._make(item, n, opt, d, draw=True) for opt, n in draws]

    def _available(self, item: str) -> int:
        """How much of the held `item` nothing has a claim on yet."""
        stock = self.have.get(item, 0)
        if item in self.expanded:
            return stock
        return max(0, stock - self.need.get(item, 0))

    def _add_need(self, item: str, n: int, d: set[str]) -> None:
        d.add(item)
        if item not in self.expanded:
            self.need[item] = self.need.get(item, 0) + n
            return
        # Demand that arrives after the item's turn is met from what is left, or not
        # at all, but never lost.
        covered = min(self.have.get(item, 0), n)
        self.have[item] = self.have.get(item, 0) - covered
        if covered < n:
            self.missing.append(Missing(item, "no source"))

    # tools: uses are summed over the whole plan; the number of tools to craft is
    # settled by re-running with `tool_make` until it covers the uses (see _expand)
    def make_for(self, tool: _Tool, uses: int) -> int:
        return max(0, math.ceil((uses - self.m.held_uses(tool)) / tool.dur))

    def required_make(self) -> dict[str, int]:
        return {
            i: n
            for i, u in self.uses.items()
            if (n := self.make_for(self.m.tool_by_item[i], u)) > 0
        }

    def _use_tool(self, tool: _Tool, uses: int, d: set[str]) -> None:
        self.uses[tool.item] += uses
        if tool.item not in self.targets:  # a held target tool still serves as target
            self.have[tool.item] = 0
        d.add(tool.item)

    def _station(self, rec: _Rec, d: set[str]) -> None:
        if rec.station == "inventory" or rec.station in self.m.known:
            return
        station_item = f"minecraft:{rec.station}"
        if rec.station in self.stations:
            d.add(station_item)
            return
        self.stations.add(rec.station)
        self.total += PLACE_STATION_TICKS
        self._add_need(station_item, 1, d)

    def _ingredients(
        self, rec: _Rec, times: int, d: set[str], *, draw: bool
    ) -> dict[str, int]:
        used: dict[str, int] = {}
        for slot, (opts, count) in enumerate(rec.ing):
            chosen = self.m.pick(opts, self.m.cost)
            self.alts[chosen] = self._stand_ins(rec, slot, opts, chosen)
            n = count * times
            used[chosen] = used.get(chosen, 0) + n
            # Stock past its turn in the expansion has nothing left to ask for: a
            # draw takes it as it is.
            if draw and self.m.free(chosen) > 0 and chosen in self.expanded:
                self.have[chosen] = self.have.get(chosen, 0) - n
            else:
                self._add_need(chosen, n, d)
        return used

    def _stand_ins(
        self, rec: _Rec, slot: int, opts: tuple[str, ...], chosen: str
    ) -> set[str]:
        """Items that serve this recipe slot as well as `chosen`: the slot's options,
        plus the same slot of the same-shaped recipes of any stand-in for the result
        (acacia planks for oak planks, so acacia logs for oak logs)."""
        group = set(opts)
        shape = [c for _, c in rec.ing]
        for alt in self.alts.get(rec.result, ()):
            for r in self.m.recs.get(alt, ()):
                if (r.out, r.station) == (rec.out, rec.station) and (
                    [c for _, c in r.ing] == shape
                ):
                    group.update(r.ing[slot][0])
        prev = self.alts.get(chosen)
        return group & prev if prev else group

    def _alternatives(self, g: _Gat, item: str) -> tuple[tuple[str, str], ...]:
        if item in self.targets and item not in self.m.flex:
            return ()  # asked for by name
        out = []
        for alt in sorted(self.alts.get(item, ())):
            h = next(
                (
                    h
                    for h in self.m.gathers.get(alt, ())
                    if h.kind == g.kind and h.rank <= g.rank and not h.need_tool
                ),
                None,
            )
            if alt != item and h is not None:
                out.append((alt, h.block))
        return tuple(out)

    # gathering
    def _gather_cost(self, g: _Gat, tool: _Tool | None, blocks: int) -> float:
        total = blocks * self.m.block_cost(g, tool)
        if tool is not None:
            before = self.uses[tool.item]
            made = self.make_for(tool, before + blocks) - self.make_for(tool, before)
            total += made * self.m.cost.get(tool.item, INF) if made else 0.0
        return total

    def _choose(self, g: _Gat, item: str, blocks: int) -> _Tool | None | bool:
        options = [
            (self._gather_cost(g, t, blocks), i, t)
            for i, t in enumerate(
                self.m.candidates(
                    g, self.graph.mining_ceiling(g, item), self.graph.barred(item)
                )
            )
        ]
        options = [o for o in options if o[0] < INF]
        return min(options)[2] if options else False

    def _bootstrap(self, g: _Gat, item: str, n: int) -> tuple[_Tool, int] | None:
        """For a gather of the very material the ceiling tool is crafted from
        (cobblestone for a stone pickaxe): (tool, blocks to mine with the lower tier
        first). The rest is mined with the tool, after it is crafted."""
        tool = self.graph.proposed_ceiling(g)
        if (
            tool is None
            or self.m.inv.get(tool.item, 0)
            or item not in self.graph.upstream(tool.item)
        ):
            return None
        material = self.m.material_of(tool, item)
        if not material:
            return None
        # every copy the plan crafts, those asked for among them, comes out of the
        # one craft step
        return tool, min(n, material * self.need.get(tool.item, 0))

    def _gather(self, item: str, n: int, opt: Option, d: set[str]) -> None:
        g: _Gat = opt[1]
        split = self._bootstrap(g, item, n)
        if split is None or n <= split[1]:
            self._mine(item, n, g, d, item)
            return
        tool, first = split
        if first > 0:
            self._mine(item, first, g, d, item)
        rest = n - first
        key = item + REST
        blocks = math.ceil(rest / g.yield_ - EPS) + g.margin
        self.deps[key] = {tool.item}
        self._use_tool(tool, blocks, self.deps[key])
        self.total += blocks * self.m.block_cost(g, tool)
        self.tasks[key] = [
            Equip(tool.item),
            self._gather_task(g, item, rest, blocks, tool),
        ]

    def _gather_task(
        self, g: _Gat, item: str, n: int, blocks: int, tool: _Tool | None
    ) -> Gather:
        return Gather(
            g.block,
            blocks,
            g.kind if tool else None,
            self.m.tier_name(g.rank),
            item,
            n,
            g.margin,
            g.yield_,
            self._alternatives(g, item),
        )

    def _mine(self, item: str, n: int, g: _Gat, d: set[str], key: str) -> None:
        blocks = math.ceil(n / g.yield_ - EPS) + g.margin
        tool = self._choose(g, item, blocks)
        if tool is False:
            self.missing.append(Missing(item, self.m.reason(item)))
            return
        extra = int(blocks * g.yield_ + EPS) - n
        if extra > 0:
            self.surplus[item] += extra
        mine = self._gather_task(g, item, n, blocks, tool)
        self.total += blocks * self.m.block_cost(g, tool)
        if tool is None:
            self.tasks[key] = [mine]
            return
        self._use_tool(tool, blocks, d)
        self.tasks[key] = [Equip(tool.item), mine]

    # mobs
    def _animals(self, mob: _Mob, n: int) -> int:
        animals = math.ceil(n / mob.yield_ - EPS) + mob.margin
        extra = int(animals * mob.yield_ + EPS) - n
        if extra > 0:
            self.surplus[mob.item] += extra
        return animals

    def _hunt(self, item: str, n: int, opt: Option, d: set[str]) -> None:
        mob: _Mob = opt[1]
        animals = self._animals(mob, n)
        weapon = self.m.weapon
        self.total += (
            animals
            * (HUNT_TICKS * self.m.weapon_factor + mob.search / SEARCH_BATCH)
            * (KNOWN_COST_FACTOR if mob.known else 1.0)
        )
        hunt = Hunt(mob.entity, animals, item, n, weapon, mob.yield_, mob.margin)
        self.tasks[item] = [Equip(weapon), hunt] if weapon else [hunt]

    def _shear(self, item: str, n: int, opt: Option, d: set[str]) -> None:
        mob: _Mob = opt[1]
        tool = self.m.tool_by_item[opt[2]]
        animals = self._animals(mob, n)
        self.total += (
            animals
            * (SHEAR_TICKS + mob.search / SEARCH_BATCH)
            * (KNOWN_COST_FACTOR if mob.known else 1.0)
        )
        self._use_tool(tool, animals, d)
        self.tasks[item] = [
            Equip(tool.item),
            Shear(mob.entity, animals, item, n, mob.yield_, mob.margin),
        ]

    # transforming
    def _transform(self, item: str, n: int, opt: Option, d: set[str]) -> None:
        tr: TransformDef = opt[1]
        tool = self.graph.transform_tool(opt, item)
        times = math.ceil(n / tr.count - EPS)
        if times * tr.count > n:
            self.surplus[item] += times * tr.count - n
        self._add_need(tr.input, times, d)
        self.total += times * TRANSFORM_OVERHEAD
        self._use_tool(tool, times, d)
        self.tasks[item] = [
            Equip(tool.item),
            Transform(tr.id, times, tr.input, item, tool.kind, times * tr.count),
        ]

    # crafting and smelting
    def _fuel(self, rec: _Rec, times: int, default: str) -> tuple[str, int]:
        """Cheapest whole-item fuel for `times` smelts; held items count nearly free."""
        total = times * (rec.cook or 200)
        best = (INF, default, math.ceil(total / dict(self.m.fuels)[default] - EPS))
        for item, ticks in self.m.fuel_choices():
            if item == rec.result or item in self.graph.barred(rec.result):
                continue
            units = math.ceil(total / ticks - EPS)
            held = min(self._available(item), units)
            # a fuel whose turn has passed only serves as far as it is already there
            if held < units and item in self.expanded:
                continue
            c = held * HELD_COST
            if held < units:
                c += (units - held) * self.m.cost_n.get(item, INF)
            if c < best[0]:
                best = (c, item, units)
        return best[1], best[2]

    def _craft(self, item: str, n: int, opt: Option, d: set[str]) -> None:
        self.tasks[item] = [self._make(item, n, opt, d, draw=False)]

    def _smelt(self, item: str, n: int, opt: Option, d: set[str]) -> None:
        self.tasks[item] = [self._make(item, n, opt, d, draw=False)]

    def _make(
        self, item: str, n: int, opt: Option, d: set[str], *, draw: bool
    ) -> Craft | Smelt:
        """The step that makes `n` of `item` by a recipe, and what it needs."""
        rec: _Rec = opt[1]
        times = math.ceil(n / rec.out - EPS)
        if times * rec.out > n:
            self.surplus[item] += times * rec.out - n
        used = self._ingredients(rec, times, d, draw=draw)
        self._station(rec, d)
        if opt[0] == "craft":
            self.total += times * CRAFT_OVERHEAD
            return Craft(
                rec.id, times, rec.station, item, tuple(used.items()), times * rec.out
            )
        self.total += times * (CRAFT_OVERHEAD + (rec.cook or 200) * SMELT_WAIT_FACTOR)
        fuel, fuel_count = self._fuel(rec, times, opt[2])
        self._add_need(fuel, fuel_count, d)
        return Smelt(
            rec.id,
            times,
            fuel,
            fuel_count,
            rec.station,
            item,
            next(iter(used)),
            times * rec.out,
        )


def food_needed(estimated_ticks: float, current_food: float) -> int:
    """Hunger points to buy for a job of `estimated_ticks`: the job uses about one
    point per FOOD_TICKS_PER_POINT ticks (working and sprinting), and the bot should
    stay above FOOD_FLOOR, so the current food above the floor is spent first."""
    use = estimated_ticks / FOOD_TICKS_PER_POINT
    return max(0, math.ceil(use - max(0.0, current_food - FOOD_FLOOR) - EPS))


def _add_food(
    m: _Model, targets: dict[str, int], food_target: int, held: Mapping[str, int]
) -> Missing | None:
    """Add the food item with the lowest cost per hunger point to `targets`."""
    foods = m.k.foods
    if not foods:
        return Missing("food", "no food table")
    need = food_target - sum(
        n * foods[i]["nutrition"] for i, n in held.items() if i in foods
    )
    if need <= 0:
        return None
    options = [
        (m.cost_n[i] / f["nutrition"], i)
        for i, f in foods.items()
        if m.cost_n.get(i, INF) < INF
    ]
    if not options:
        return Missing("food", "no food source")
    item = min(options)[1]
    count = math.ceil(need / foods[item]["nutrition"] - EPS)
    targets[item] = targets.get(item, 0) + held.get(item, 0) + count
    return None


Expansion = tuple[_Expander, list[Task]]


Draws = Mapping[str, Sequence[Option]]  # item -> recipes to plan from stock


def _expand(
    m: _Model,
    targets: Mapping[str, int],
    policy: dict[str, int],
    from_stock: Draws,
) -> Expansion:
    make: dict[str, int] = {}
    for _ in range(MAX_TOOL_PASSES):
        ex = _Expander(m, PlanGraph(m, policy, from_stock), targets, make)
        ex.run()
        required = ex.required_make()
        if all(n <= make.get(t, 0) for t, n in required.items()):
            break
        make = {t: max(make.get(t, 0), required.get(t, 0)) for t in make | required}
    return ex, _insert_stations(_schedule(ex.tasks, ex.deps), ex.stations)


def _better(candidate: Expansion, best: Expansion) -> bool:
    """Whether the candidate gets more of what is wanted, or as much for less."""
    return (len(candidate[0].missing), candidate[0].total) < (
        len(best[0].missing),
        best[0].total - 1e-6,
    )


def _best_expansion(m: _Model, targets: Mapping[str, int]) -> Expansion:
    """The cheapest expansion. A price per item cannot tell whether the stock held of
    something is worth the station and fuel it takes to turn into what is wanted, so
    each such draw the sources leave out is tried on the whole plan."""
    drawn: dict[str, Sequence[Option]] = {}
    best = _best_tools(m, targets, drawn)
    tried: set[str] = set()
    while True:
        ex = best[0]
        item = next((i for i in ex.demanded if i not in tried and ex.undrawn(i)), None)
        if item is None:
            return best
        tried.add(item)
        trial = {**drawn, item: ex.undrawn(item)}
        candidate = _best_tools(m, targets, trial)
        if _better(candidate, best):
            best, drawn = candidate, trial


def _best_tools(m: _Model, targets: Mapping[str, int], from_stock: Draws) -> Expansion:
    """Tool progression (G2/G3): expand once with the per-item tool logic, then try
    a tier ceiling per tool kind (all gathers of that kind that the ceiling tool is
    not itself built from use it) and keep a ceiling when the whole plan is cheaper
    across ALL block types. Coordinate descent over the kinds, most mined first."""
    best = _expand(m, targets, {}, from_stock)
    policy: dict[str, int] = {}
    mined: Counter[str] = Counter()
    for t in best[1]:
        if isinstance(t, Gather) and t.tool_kind and t.tool_kind != "shears":
            mined[t.tool_kind] += t.count
        elif isinstance(t, Transform):
            mined[t.tool_kind] += t.count
    for kind, _ in mined.most_common():
        for rank in m.policy_ranks(kind):
            trial = {**policy, kind: rank}
            cand = _expand(m, targets, trial, from_stock)
            if _better(cand, best):
                best, policy = cand, trial
    return best


def plan(
    targets: Mapping[str, int],
    inventory: Inventory,
    knowledge: Knowledge,
    stations: Mapping[str, object] | None = None,
    *,
    executable_stations: Collection[str] = DEFAULT_STATIONS,
    known_blocks: Collection[str] = (),
    prefer: Mapping[str, float] | None = None,
    food_target: int | None = None,
    storage: Iterable[Mapping[str, Any]] | None = None,
    with_chest: bool = True,
    spare_chest: bool = False,
    starter_tools: bool = False,
    kit: GatherOptions | None = None,
    keep: Collection[str] = (),  # items a deposit never puts away
) -> PlanResult:
    """Ordered tasks that turn `inventory` into `targets`; unreachable parts are
    reported in `missing` instead of raising.

    `inventory` is `{item: count}` or the body's observe list of
    `{item, count, damage, max_damage}` (remaining durability is used).
    `prefer` maps item ids to cost multipliers (below 1 favours the item); it
    defaults to DEFAULT_PREFER (oak). `known_blocks` are block ids and entity ids
    seen nearby: they are gatherable and cheap to find.
    `food_target` is a number of hunger points to have on top of the targets: the
    cheapest food (hunt, then smelt the meat) is added. `storage` lists known
    containers `{"kind", "pos", "contents"}`; their contents count as available
    behind a Withdraw. (`with_chest` and `spare_chest` are internal: they stop the
    chest-first retry and reserve one carried chest for storage.) When the plan
    would exceed the inventory, gathers are batched with Deposits and a container
    is placed (see gather_storage). `starter_tools` follows the player method for a
    stone pickaxe target: a wooden pickaxe and shovel first (while no stone
    pickaxe is held), and a stone axe and shovel with the stone pickaxe."""
    counts, wear = normalize_inventory(inventory)
    boxes = [dict(b) for b in storage or ()]
    planned = Counter(counts)
    if spare_chest:  # one carried chest is kept back to be placed as storage
        planned[CHEST] -= 1
    reachable = +planned + container_contents(boxes)
    wishes = {i: n for i, n in targets.items() if n > 0}
    named = {i: n for i, n in wishes.items() if not i.startswith("#")}
    m = _Model(
        knowledge,
        reachable,
        wear,
        stations or {},
        executable_stations,
        known_blocks,
        DEFAULT_PREFER if prefer is None else prefer,
        stock=held_stock(named, [], reachable),
    )
    goal, m.groups, quotas, group_missing = _group_targets(m, wishes, counts)
    flexible = frozenset(m.groups)
    m.flex = flexible
    if starter_tools and STONE_PICKAXE in goal:
        goal = _with_starter_tools(goal, counts)
    food_gap = (
        _add_food(m, goal, food_target, reachable)
        if food_target and food_target > 0
        else None
    )
    m.reserve(held_stock(goal, quotas, reachable, counts))
    ex, ordered = _best_expansion(m, goal)
    if kit is not None and (extra := kit_targets(ordered, counts, knowledge, kit)):
        # ore ahead: carry a table, spare pickaxes and logs down (gather_kit)
        m.flex = (frozenset(extra) - goal.keys()) | flexible
        goal = {**goal, **{i: max(n, goal.get(i, 0)) for i, n in extra.items()}}
        m.reserve(held_stock(goal, quotas, reachable, counts))
        ex, ordered = _best_expansion(m, goal)
    done = add_storage(ordered, counts, boxes, knowledge, goal, keep=keep)
    if done.needs_chest and with_chest:
        return _chest_first(
            targets, inventory, knowledge, stations, boxes, food_target,
            executable_stations, known_blocks, prefer, starter_tools, kit, keep,
        )  # fmt: skip
    missing = (*group_missing, *ex.missing, *([food_gap] if food_gap else ()))
    tasks = _starter_first(done.tasks) if starter_tools else done.tasks
    return PlanResult(tasks, missing, ex.total, dict(ex.surplus), done.stored)


def group_members(knowledge: Knowledge, item: str) -> tuple[str, ...]:
    """The items a target stands for: a tag's members (``#minecraft:logs``: any wood),
    else the item itself."""
    if item.startswith("#"):
        return tuple(knowledge.item_tags.get(item, ()))
    return (item,)


def _group_targets(
    m: _Model, goal: Mapping[str, int], counts: Mapping[str, int]
) -> tuple[dict[str, int], dict[str, frozenset[str]], list[Quota], list[Missing]]:
    """Group targets (``#tag``) as one member. Members held of any kind count; the
    rest is planned as one member with every other member as a stand-in, so the runner
    takes whichever is closest (and a crafted member's ingredient slot takes any of the
    members' ingredients: any log for planks). The member planned is one seen nearby,
    else the cheapest to get (held ingredients, then the oak preference). Each re-plan
    recomputes this from the inventory. Returns (goal, {member planned: members},
    what each group keeps of the members held, missing)."""
    out: dict[str, int] = {}
    groups: dict[str, frozenset[str]] = {}
    quotas: list[Quota] = []
    missing: list[Missing] = []
    for item, n in goal.items():
        if not item.startswith("#"):
            out[item] = max(n, out.get(item, 0))
            continue
        members = group_members(m.k, item)
        quotas.append((members, n))
        found = [i for i in members if m.cost.get(i, INF) < INF]
        if not found:
            missing.append(Missing(item, "no member of this group can be got"))
            continue
        need = n - sum(counts.get(i, 0) for i in members)
        if need <= 0:
            continue
        seen = [
            i
            for i in found
            if any(h.block in m.known_blocks for h in m.gathers.get(i, ()))
        ]
        rep = min(seen or found, key=lambda i: (m.cost[i], m.prefer.get(i, 1.0), i))
        out[rep] = max(out.get(rep, 0), counts.get(rep, 0) + need)
        groups[rep] = frozenset(members)
    return out, groups, quotas, missing


STONE_PICKAXE = "minecraft:stone_pickaxe"
# The wooden pickaxe is not listed: mining stone makes the planner craft it already.
# No wooden axe: the stone axe follows within a minute, so logs wait for it.
STARTER_WOODEN = ("minecraft:wooden_shovel",)
STARTER_STONE = ("minecraft:stone_axe", "minecraft:stone_shovel")
ADVANCED_PICKAXES = tuple(
    f"minecraft:{t}_pickaxe" for t in ("iron", "diamond", "netherite")
)


def _starter_first(tasks):
    """Wooden starter tools are crafted before the first cobblestone gather. Nothing in
    the plan consumes them, so a replan would put them last; the route planner digs
    dirt only with a shovel on the hotbar (live run 20261102T021647512245Z: its dig to
    buried stone stalled until the staircase did the work by hand)."""
    starter = [t for t in tasks if getattr(t, "recipe_id", None) in STARTER_WOODEN]
    if not starter:
        return tasks
    rest = [t for t in tasks if all(t is not s for s in starter)]
    at = next(
        (
            n
            for n, t in enumerate(rest)
            if isinstance(t, Gather) and t.item == "minecraft:cobblestone"
        ),
        len(rest),
    )
    return (*rest[:at], *starter, *rest[at:])


def _with_starter_tools(
    goal: dict[str, int], held: Mapping[str, int]
) -> dict[str, int]:
    extra = list(STARTER_STONE)
    # stays in the plan while a stone pickaxe is held: the schedule may craft it first
    if not any(held.get(p, 0) > 0 for p in ADVANCED_PICKAXES):
        extra += STARTER_WOODEN
    # held tools stay out of the goal: the planner's tool logic re-crafts a held tool
    # that is also a target
    return {**{i: 1 for i in extra if not held.get(i, 0)}, **goal}


def _chest_first(
    targets,
    inventory,
    knowledge,
    stations,
    boxes,
    food_target,
    executable,
    known,
    prefer,
    starter_tools=False,
    kit=None,
    keep=(),
) -> PlanResult:
    """No container to deposit into: plan a chest on its own first, replay it to get
    the inventory and stations it leaves behind, and plan the job from there with
    the chest in hand. (A chest inside the main plan would be crafted only after
    the bulk crafts that need the space.)"""
    kw: dict[str, Any] = {
        "executable_stations": executable,
        "known_blocks": known,
        "prefer": prefer,
        "storage": boxes,
        "with_chest": False,
        "starter_tools": starter_tools,
        "kit": kit,
        "keep": keep,
    }
    pre = plan({CHEST: 1}, inventory, knowledge, stations, **{**kw, "kit": None})
    replay = Replay(knowledge, inventory, stations, boxes)
    for i, t in enumerate(pre.tasks):
        replay.step(i, t)
    placed = {s: True for s in replay.placed if s != "inventory"}
    after = [
        {**b, "contents": dict(replay.boxes.get(_box_key(b), b.get("contents") or {}))}
        for b in boxes
    ]
    main = plan(
        targets,
        replay.snapshot(),
        knowledge,
        placed,
        **{**kw, "storage": after, "spare_chest": True},
        food_target=food_target,
    )
    return PlanResult(
        (*pre.tasks, *main.tasks),
        (*pre.missing, *main.missing),
        pre.estimated_cost + main.estimated_cost,
        main.surplus,
        main.stored,
    )


def _box_key(box: Mapping[str, Any]) -> Any:
    return tuple(box["pos"]) if box.get("pos") is not None else "placed"


def _schedule(tasks: dict[str, list[Task]], deps: dict[str, set[str]]) -> list[Task]:
    """Dependencies first; among ready items keep the current group (gather, one
    station) together, otherwise take the cheapest group first."""

    def needs(i: str) -> set[str]:  # transitive dependencies of i
        seen: set[str] = set()
        todo = list(deps.get(i, ()))
        while todo:
            c = todo.pop()
            if c not in seen:
                seen.add(c)
                todo.extend(deps.get(c, ()))
        return seen

    def waiting(i: str, c: str) -> bool:
        """Is `i` still waiting for `c`? A split gather `c` is only complete when
        its second half is done, except for the tool crafted in between."""
        if c in tasks and c not in done:
            return True
        # the item's other parts, unless the part itself comes after this step
        return any(
            part in tasks and part not in done and i not in needs(part)
            for part in (c + REST, c + STOCK)
        )

    remaining = list(reversed(tasks))
    done: set[str] = set()
    out: list[Task] = []
    last = None
    while remaining:
        ready = [
            i for i in remaining if not any(waiting(i, c) for c in deps.get(i, ()))
        ]
        ready = (
            ready or remaining[:1]
        )  # unreachable unless the choice graph had a cycle
        pick = min(
            ready,
            key=lambda i: (
                -1
                if _group(tasks[i][-1]) == last
                else GROUP_RANK.get(_group(tasks[i][-1]), 9),
                remaining.index(i),
            ),
        )
        remaining.remove(pick)
        done.add(pick)
        out.extend(tasks[pick])
        last = _group(tasks[pick][-1])
    return out


def _insert_stations(ordered: list[Task], wanted: set[str]) -> list[Task]:
    out: list[Task] = []
    placed: set[str] = set()
    for task in ordered:
        station = task.station if isinstance(task, Craft | Smelt) else None
        if station in wanted and station not in placed:
            placed.add(station)
            out.append(PlaceStation(station))
        out.append(task)
    return out
