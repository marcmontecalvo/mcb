"""How each item of a plan is to be got, and what that takes (Java: ``PlanGraph``).

An item has the option for what must be got (`selected`), and its draws: recipes that
make it out of free stock, as far as the stock goes.
"""

from __future__ import annotations

import math
from collections.abc import Mapping, Sequence
from enum import IntEnum
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from mclab.gather_plan import Option, _Gat, _Model, _Tool

INF = math.inf
MADE = ("craft", "smelt")  # the options that are recipes: (kind, recipe, ...)


class Edge(IntEnum):
    """Why an item is expanded before another, the firmest reason first."""

    NEEDED = 0  # the option cannot do without it
    DRAW = 1  # a draw cannot do without getting it
    TOOL = 2  # the tool made to mine with; another tool might do
    FUEL = 3  # one of the fuels that might be burnt
    STOCK = 4  # a draw takes it from stock, so this is only the order of preference


Edges = dict[str, Edge]  # in the order the items are visited


def _add(children: Edges, child: str, edge: Edge) -> None:
    if child not in children or edge < children[child]:
        children[child] = edge


class PlanGraph:
    def __init__(
        self,
        m: _Model,
        ceilings: Mapping[str, int],  # tool kind -> tier rank ceiling (G2)
        from_stock: Mapping[str, Sequence[Option]],
    ) -> None:
        """`from_stock` are draws to plan beyond those the cheapest options with the
        stock at hand give."""
        self.m = m
        self.ceilings = ceilings
        self.selected: dict[str, Option] = dict(m.best)
        self._draws: dict[str, list[Option]] = {}
        # items an item no longer waits for: with a tool or a fuel among them, one it
        # may not use either
        self._barred: dict[str, set[str]] = {}
        self._upstream: dict[str, frozenset[str]] = {}
        # A price with stock in it holds only as far as the stock does. Past that the
        # item is got as with none.
        for item, option in m.best.items():
            if option[0] not in MADE or not m.takes_free(option[1]):
                continue
            fresh = m.best_n.get(item)
            if fresh is not None and fresh[0] in MADE and fresh[1] == option[1]:
                continue
            self._draws[item] = [option]
            if fresh is None:
                del self.selected[item]
            else:
                self.selected[item] = fresh
        for item, options in from_stock.items():
            for option in options:
                if all(d[1] != option[1] for d in self.draws(item)):
                    self._draws.setdefault(item, []).append(option)

    def draws(self, item: str) -> list[Option]:
        return self._draws.get(item, [])

    def barred(self, item: str) -> frozenset[str]:
        return frozenset(self._barred.get(item, ()))

    # ---- order ------------------------------------------------------------
    def consumers_first(self, roots: Sequence[str]) -> list[str]:
        """Topological order of the graph, consumers before ingredients. Every cycle
        is opened first (see `_open`)."""
        while True:
            finished: list[str] = []
            visited: set[str] = set()
            cycle: list[str] = []
            for root in roots:
                self._visit(root, [], visited, finished, cycle)
            if not cycle or not self._open(cycle):
                return finished[::-1]
            self._upstream.clear()

    def _visit(
        self,
        item: str,
        path: list[str],
        visited: set[str],
        finished: list[str],
        cycle: list[str],
    ) -> None:
        if item in path:
            if not cycle:
                cycle.extend(path[path.index(item) :])
            return
        if item in visited:
            return
        visited.add(item)
        path.append(item)
        for child in self._children(item, use_ceiling=True):
            self._visit(child, path, visited, finished, cycle)
        path.pop()
        finished.append(item)

    def _open(self, cycle: list[str]) -> bool:
        """Opens one cycle, giving up as little as it can: the held price of the item
        the cycle re-enters, then a mere preference of order, a draw, the held price of
        another item of the cycle, and last the choice of a tool or fuel."""
        if (
            self._fresh(cycle[0])
            or self._give(cycle, Edge.STOCK)
            or self._give(cycle, Edge.DRAW)
        ):
            return True
        if any(self._fresh(item) for item in cycle):
            return True
        # Of the tools, the one dearest to make with nothing held goes first: it is
        # the one least fit to get the means of anything else.
        dearest = sorted(cycle, key=lambda i: self.m.cost_n.get(i, INF), reverse=True)
        return any(self._give(cycle, Edge.TOOL, tool) for tool in dearest) or (
            self._give(cycle, Edge.FUEL)
        )

    def _fresh(self, item: str) -> bool:
        fresh = self.m.best_n.get(item)
        if fresh is None or fresh == self.selected.get(item):
            return False
        self.selected[item] = fresh
        return True

    def _give(self, cycle: list[str], kind: Edge, only: str | None = None) -> bool:
        """Gives up the first edge of the cycle that is of the `kind`, and leads to
        `only` if that is named."""
        for i, item in enumerate(cycle):
            child = cycle[(i + 1) % len(cycle)]
            if self._children(item, use_ceiling=True).get(child) != kind:
                continue
            if only is not None and only != child:
                continue
            if kind == Edge.DRAW:
                self._draws[item] = [
                    d for d in self.draws(item) if self._drawn(d).get(child) != kind
                ]
            elif kind != Edge.TOOL or self._another_tool(item, child):
                self._barred.setdefault(item, set()).add(child)
            else:
                continue
            return True
        return False

    def _another_tool(self, item: str, tool: str) -> bool:
        option = self.selected.get(item)
        if option is None or option[0] != "gather":
            return False
        g = option[1]
        return bool(
            self.m.candidates(
                g, self.mining_ceiling(g, item), self.barred(item) | {tool}
            )
        )

    # ---- edges ------------------------------------------------------------
    def _children(self, item: str, *, use_ceiling: bool) -> Edges:
        """What `item` may add to the demand for, so is expanded before."""
        children: Edges = {}
        option = self.selected.get(item)
        if option is not None:
            for child, edge in self._sourced(item, option, use_ceiling).items():
                _add(children, child, edge)
        for draw in self.draws(item):
            for child, edge in self._drawn(draw).items():
                _add(children, child, edge)
        for child in self.barred(item):
            children.pop(child, None)
        return children

    def _sourced(self, item: str, option: Option, use_ceiling: bool) -> Edges:
        children: Edges = {}
        kind = option[0]
        if kind == "shear":
            _add(children, option[2], Edge.NEEDED)
        elif kind == "gather":
            g = option[1]
            ceiling = self.mining_ceiling(g, item) if use_ceiling else None
            tools = self.m.candidates(g, ceiling, self.barred(item))
            for tool in tools:
                if tool is None:
                    continue
                held = self.m.inv.get(tool.item, 0)
                # An unworn held tool adds no demand; an ordering edge to it would
                # only close the tool <-> material cycle.
                if held and self.m.held_uses(tool) >= held * tool.dur:
                    continue
                # a worn one is waited for as firmly as the gather depends on it
                needed = held and len(tools) == 1
                _add(children, tool.item, Edge.NEEDED if needed else Edge.TOOL)
        elif kind == "transform":
            tool = (
                self.transform_tool(option, item)
                if use_ceiling
                else self.m.tool_by_item[option[2]]
            )
            _add(children, option[1].input, Edge.NEEDED)
            _add(children, tool.item, Edge.NEEDED)
        elif kind in MADE:
            self._recipe_children(children, option, draw=False)
        return children

    def _drawn(self, draw: Option) -> Edges:
        children: Edges = {}
        self._recipe_children(children, draw, draw=True)
        return children

    def _recipe_children(self, children: Edges, option: Option, *, draw: bool) -> None:
        m, rec = self.m, option[1]
        needed = Edge.DRAW if draw else Edge.NEEDED
        for opts, _ in rec.ing:
            chosen = m.pick(opts, m.cost)
            _add(
                children, chosen, Edge.STOCK if draw and m.free(chosen) > 0 else needed
            )
        if rec.station != "inventory" and rec.station not in m.known:
            _add(children, f"minecraft:{rec.station}", needed)
        if option[0] == "smelt":
            # the smelted item itself is never burnt (coal from coal ore)
            for fuel, _ in m.fuel_choices():
                if fuel != rec.result:
                    _add(children, fuel, Edge.FUEL)

    # ---- tool ceilings (G2) -----------------------------------------------
    def proposed_ceiling(self, g: _Gat) -> _Tool | None:
        """The ceiling tool the tool-progression pass fixed for this gather, if any."""
        if g.need_tool or not g.kind:
            return None
        rank = self.ceilings.get(g.kind)
        if rank is None or g.rank > rank:
            return None
        return self.m.ceiling_tool(g.kind, rank)

    def mining_ceiling(self, g: _Gat, item: str) -> _Tool | None:
        """Gathers of items the ceiling tool itself is made from keep the lowest-tier
        logic."""
        tool = self.proposed_ceiling(g)
        if tool is None or item in self.upstream(tool.item):
            return None
        return tool

    def transform_tool(self, option: Option, item: str) -> _Tool:
        """Tool for a transform: the ceiling tool when one is set, the output is not
        part of it and the option's tool is not held; else the option's."""
        transform, default = option[1], self.m.tool_by_item[option[2]]
        rank = self.ceilings.get(transform.tool)
        if rank is None or self.m.inv.get(default.item, 0):
            return default
        tool = self.m.ceiling_tool(transform.tool, rank)
        if tool is None or item in self.upstream(tool.item):
            return default
        return tool

    def upstream(self, tool_item: str) -> frozenset[str]:
        """What the tool is, directly or through others, got from."""
        if tool_item not in self._upstream:
            seen: set[str] = set()
            pending = [tool_item]
            while pending:
                item = pending.pop()
                if item in seen:
                    continue
                seen.add(item)
                pending.extend(
                    child
                    for child, edge in self._children(item, use_ceiling=False).items()
                    if edge != Edge.STOCK
                )
            self._upstream[tool_item] = frozenset(seen)
        return self._upstream[tool_item]
