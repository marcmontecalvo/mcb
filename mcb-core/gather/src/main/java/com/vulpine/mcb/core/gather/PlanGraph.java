package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.gather.CostModel.Making;
import com.vulpine.mcb.core.gather.CostModel.Source;
import com.vulpine.mcb.core.gather.GatherSources.Block;
import com.vulpine.mcb.core.gather.ToolPolicy.Tool;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How each item is to be got, and what that takes. An item has the source for what must be got, and its draws: recipes
 * that make it out of free stock, as far as the stock goes.
 */
final class PlanGraph {
    /** Why an item is expanded before another, the firmest reason first. */
    private enum Edge {
        /** The source cannot do without it. */
        NEEDED,
        /** A draw cannot do without getting it. */
        DRAW,
        /** The tool made to mine with; another tool might do. */
        TOOL,
        /** One of the fuels that might be burnt. */
        FUEL,
        /** A draw takes it from stock, so this is only the order of preference. */
        STOCK
    }

    private final CostModel model;
    private final Map<String, Integer> ceilings;
    private final Replacements replacements;
    private final Map<String, Set<String>> upstream = new HashMap<>();
    /** Items an item no longer waits for: with a tool or a fuel among them, one it may not use either. */
    private final Map<String, Set<String>> barred = new HashMap<>();
    /** Held tools an item mines with but is no longer expanded before: it may still use them. */
    private final Map<String, Set<String>> unordered = new HashMap<>();
    final Map<String, Source> selected;
    final Map<String, List<Making>> draws = new HashMap<>();

    /** @param fromStock draws to plan beyond those the cheapest sources with the stock at hand give */
    PlanGraph(CostModel model, Map<String, Integer> ceilings, Replacements replacements,
              Map<String, List<Making>> fromStock) {
        this.model = model;
        this.ceilings = ceilings;
        this.replacements = replacements;
        selected = new LinkedHashMap<>(model.held.best());
        // A price with stock in it holds only as far as the stock does. Past that the item is got as with none.
        model.held.best().forEach((item, source) -> {
            if (!(source instanceof Making making) || !model.takesFree(making.recipe())) return;
            Source fresh = model.fresh.best().get(item);
            if (fresh instanceof Making other && other.recipe().equals(making.recipe())) return;
            draws.put(item, new ArrayList<>(List.of(making)));
            if (fresh == null) selected.remove(item);
            else selected.put(item, fresh);
        });
        fromStock.forEach((item, makings) -> makings.forEach(making -> {
            if (draws(item).stream().noneMatch(d -> d.recipe().equals(making.recipe()))) {
                draws.computeIfAbsent(item, ignored -> new ArrayList<>()).add(making);
            }
        }));
    }

    List<Making> draws(String item) {
        return draws.getOrDefault(item, List.of());
    }

    Set<String> barred(String item) {
        return barred.getOrDefault(item, Set.of());
    }

    List<String> consumersFirst(Set<String> roots) {
        while (true) {
            var finished = new ArrayList<String>();
            var path = new ArrayList<String>();
            var visited = new HashSet<String>();
            var cycle = new ArrayList<String>();
            for (String root : roots) visit(root, path, visited, finished, cycle);
            if (cycle.isEmpty() || !open(cycle)) return finished.reversed();
            upstream.clear();
        }
    }

    private void visit(String item, List<String> path, Set<String> visited, List<String> finished, List<String> cycle) {
        int at = path.indexOf(item);
        if (at >= 0) {
            if (cycle.isEmpty()) cycle.addAll(path.subList(at, path.size()));
            return;
        }
        if (!visited.add(item)) return;
        path.add(item);
        for (String child : children(item, true).keySet()) visit(child, path, visited, finished, cycle);
        path.removeLast();
        finished.add(item);
    }

    /**
     * Opens one cycle, giving up as little as it can: first the order before a held tool, which costs nothing (the
     * copies that replace its wear are asked for from the start of the pass, so no demand for them comes from the
     * mining); then the held price of the item the cycle re-enters, a mere preference of order, a draw, the held price
     * of another item of the cycle, and last the choice of a tool or fuel.
     * Of the tools, the one dearest to make with nothing held goes first: it is the one least fit to get the means of
     * anything else.
     */
    private boolean open(List<String> cycle) {
        if (unorderHeldTool(cycle) || fresh(cycle.getFirst()) || give(cycle, Edge.STOCK) || give(cycle, Edge.DRAW)) return true;
        for (String item : cycle) if (fresh(item)) return true;
        return giveTool(cycle) || give(cycle, Edge.FUEL);
    }

    private boolean unorderHeldTool(List<String> cycle) {
        for (int i = 0; i < cycle.size(); i++) {
            String item = cycle.get(i);
            String tool = cycle.get((i + 1) % cycle.size());
            if (!(selected.get(item) instanceof CostModel.Mining) || !model.inventory.has(tool, 1)) continue;
            Edge edge = children(item, true).get(tool);
            if (edge != Edge.TOOL && edge != Edge.NEEDED || !sourcedTool(item, tool)) continue;
            unordered.computeIfAbsent(item, ignored -> new HashSet<>()).add(tool);
            return true;
        }
        return false;
    }

    /** Whether {@code tool} is one the item's mining may use, so the edge to it is the mining's and not a recipe's. */
    private boolean sourcedTool(String item, String tool) {
        var mining = (CostModel.Mining) selected.get(item);
        return model.miningTools(mining.block(), model.held.cost(), miningCeiling(mining.block(), item), barred(item))
            .stream().anyMatch(t -> t != null && t.item().equals(tool));
    }

    private boolean giveTool(List<String> cycle) {
        var dearestFirst = cycle.stream()
            .sorted(Comparator.comparingDouble((String tool) -> CostModel.price(model.fresh.cost(), tool)).reversed()).toList();
        return dearestFirst.stream().anyMatch(tool -> give(cycle, Edge.TOOL, tool));
    }

    private boolean fresh(String item) {
        Source fresh = model.fresh.best().get(item);
        if (fresh == null || fresh.equals(selected.get(item))) return false;
        selected.put(item, fresh);
        return true;
    }

    private boolean give(List<String> cycle, Edge kind) {
        return give(cycle, kind, null);
    }

    /** Gives up the first edge of the cycle that is of the {@code kind}, and leads to {@code only} if that is named. */
    private boolean give(List<String> cycle, Edge kind, String only) {
        for (int i = 0; i < cycle.size(); i++) {
            String item = cycle.get(i);
            String child = cycle.get((i + 1) % cycle.size());
            if (children(item, true).get(child) != kind || only != null && !only.equals(child)) continue;
            if (kind == Edge.DRAW) {
                draws.get(item).removeIf(draw -> drawn(item, draw).get(child) == Edge.DRAW);
            } else if (kind != Edge.TOOL || anotherTool(item, child)) {
                barred.computeIfAbsent(item, ignored -> new HashSet<>()).add(child);
            } else {
                continue;
            }
            return true;
        }
        return false;
    }

    private boolean anotherTool(String item, String tool) {
        if (!(selected.get(item) instanceof CostModel.Mining mining)) return false;
        var without = new HashSet<>(barred(item));
        without.add(tool);
        return !model.miningTools(mining.block(), model.held.cost(), miningCeiling(mining.block(), item), without).isEmpty();
    }

    /** What {@code item} may add to the demand for, so is expanded before. */
    private Map<String, Edge> children(String item, boolean useCeiling) {
        var children = new LinkedHashMap<String, Edge>();
        var source = selected.get(item);
        if (source != null) sourced(item, source, useCeiling).forEach((child, edge) -> add(children, child, edge));
        for (Making draw : draws(item)) drawn(item, draw).forEach((child, edge) -> add(children, child, edge));
        children.keySet().removeAll(barred(item));
        children.keySet().removeAll(unordered.getOrDefault(item, Set.of()));
        return children;
    }

    private static void add(Map<String, Edge> children, String child, Edge edge) {
        children.merge(child, edge, (a, b) -> a.compareTo(b) <= 0 ? a : b);
    }

    private Map<String, Edge> sourced(String item, Source source, boolean useCeiling) {
        var children = new LinkedHashMap<String, Edge>();
        switch (source) {
            case CostModel.Mob mob -> {
                if (mob.tool() != null) add(children, mob.tool().item(), Edge.NEEDED);
            }
            case CostModel.Mining mining -> {
                var tools = model.miningTools(mining.block(), model.held.cost(),
                    useCeiling ? miningCeiling(mining.block(), item) : null, barred(item));
                for (var tool : tools) {
                    if (tool == null || replacements.of(item).unwaited().contains(tool.item())) continue;
                    boolean held = model.inventory.has(tool.item(), 1);
                    // An unworn held tool adds no demand; an ordering edge to it would only close a cycle.
                    if (held && ToolPolicy.heldUses(model.inventory, tool)
                        >= model.inventory.count(tool.item()) * tool.durability()) continue;
                    // A worn one is waited for as firmly as the gather depends on it.
                    add(children, tool.item(), held && tools.size() == 1 ? Edge.NEEDED : Edge.TOOL);
                }
            }
            case CostModel.Conversion conversion -> {
                add(children, conversion.transform().input(), Edge.NEEDED);
                add(children, (useCeiling ? transformTool(conversion, item) : conversion.tool()).item(), Edge.NEEDED);
            }
            case Making making -> recipeChildren(children, making, false);
        }
        return children;
    }

    private Map<String, Edge> drawn(String item, Making draw) {
        var children = new LinkedHashMap<String, Edge>();
        recipeChildren(children, draw, true);
        return children;
    }

    private void recipeChildren(Map<String, Edge> children, Making making, boolean draw) {
        var recipe = making.recipe();
        Edge needed = draw ? Edge.DRAW : Edge.NEEDED;
        for (var input : recipe.inputs()) {
            String chosen = CostModel.pick(input, model.held.cost());
            add(children, chosen, draw && model.free(chosen) > 0 ? Edge.STOCK : needed);
            // A source may need more than the cheapest option's stack, and take the option cheapest past it.
            if (!draw) add(children, model.pickInBulk(input), needed);
        }
        if (!model.hasStation(recipe.station())) add(children, recipe.station().block(), needed);
        if (making.fuel() != null) for (var fuel : model.expansionFuels) {
            if (!fuel.item().equals(recipe.output())) add(children, fuel.item(), Edge.FUEL);
        }
    }

    Tool proposedCeiling(Block block) {
        if (block.kind() == null || block.required()) return null;
        Integer rank = ceilings.get(block.kind());
        return rank == null || rank < block.rank() ? null : model.ceiling(block.kind(), rank);
    }

    Tool miningCeiling(Block block, String item) {
        Tool ceiling = proposedCeiling(block);
        return ceiling != null && !upstream(ceiling).contains(item) ? ceiling : null;
    }

    Tool transformTool(CostModel.Conversion conversion, String item) {
        Tool tool = conversion.tool();
        Integer rank = ceilings.get(tool.kind());
        if (rank == null || model.inventory.has(tool.item(), 1)) return tool;
        Tool ceiling = model.ceiling(tool.kind(), rank);
        return ceiling == null || upstream(ceiling).contains(item) ? tool : ceiling;
    }

    /** What the tool is, directly or through others, got from. */
    Set<String> upstream(Tool tool) {
        var known = upstream.get(tool.item());
        if (known != null) return known;
        var found = new HashSet<String>();
        var pending = new ArrayDeque<String>();
        pending.add(tool.item());
        while (!pending.isEmpty()) {
            String item = pending.removeLast();
            if (!found.add(item)) continue;
            children(item, false).forEach((child, edge) -> {
                if (edge != Edge.STOCK) pending.add(child);
            });
        }
        upstream.put(tool.item(), found);
        return found;
    }
}
