package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.gather.CostModel.Source;
import com.vulpine.mcb.core.gather.GatherSources.Block;
import com.vulpine.mcb.core.gather.ToolPolicy.Tool;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class PlanGraph {
    private final CostModel model;
    private final Map<String, Integer> ceilings;
    private final Replacements replacements;
    private final Map<String, Set<String>> upstream = new HashMap<>();
    final Map<String, Source> selected;

    PlanGraph(CostModel model, Map<String, Integer> ceilings, Replacements replacements) {
        this.model = model;
        this.ceilings = ceilings;
        this.replacements = replacements;
        selected = new LinkedHashMap<>(model.held.best());
    }

    List<String> consumersFirst(Set<String> roots) {
        while (true) {
            var finished = new ArrayList<String>();
            var visiting = new HashSet<String>();
            var visited = new HashSet<String>();
            var cycles = new ArrayList<String>();
            for (String root : roots) visit(root, visiting, visited, finished, cycles);
            if (cycles.isEmpty()) return finished.reversed();
            String item = cycles.getFirst();
            Source fresh = model.fresh.best().get(item);
            if (fresh == null || fresh.equals(selected.get(item))) return finished.reversed();
            selected.put(item, fresh);
        }
    }

    private void visit(String item, Set<String> visiting, Set<String> visited, List<String> finished, List<String> cycles) {
        if (visiting.contains(item)) {
            cycles.add(item);
            return;
        }
        if (!visited.add(item)) return;
        visiting.add(item);
        for (String child : children(item, selected.get(item), true)) visit(child, visiting, visited, finished, cycles);
        visiting.remove(item);
        finished.add(item);
    }

    private List<String> children(String item, Source source, boolean useCeiling) {
        if (source == null) return List.of();
        return switch (source) {
            case CostModel.Mob mob -> mob.tool() == null ? List.of() : List.of(mob.tool().item());
            case CostModel.Mining mining -> model.miningTools(mining.block(), model.held.cost(),
                useCeiling ? miningCeiling(mining.block(), item) : null).stream().filter(tool -> tool != null
                    && !replacements.of(item).unwaited().contains(tool.item())
                    && (!model.inventory.has(tool.item(), 1) || ToolPolicy.heldUses(model.inventory, tool)
                        < model.inventory.count(tool.item()) * tool.durability())).map(Tool::item).toList();
            case CostModel.Conversion conversion -> List.of(conversion.transform().input(),
                (useCeiling ? transformTool(conversion, item) : conversion.tool()).item());
            case CostModel.Making making -> recipeChildren(making);
        };
    }

    private List<String> recipeChildren(CostModel.Making making) {
        var recipe = making.recipe();
        var children = new ArrayList<String>();
        for (var input : recipe.inputs()) children.add(CostModel.pick(input, model.held.cost()));
        if (!model.hasStation(recipe.station())) children.add(recipe.station().block());
        if (making.fuel() != null) for (var fuel : model.expansionFuels) {
            if (!fuel.item().equals(recipe.output())) children.add(fuel.item());
        }
        return children;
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

    Set<String> upstream(Tool tool) {
        return upstream.computeIfAbsent(tool.item(), i -> {
            var found = new HashSet<String>();
            var pending = new ArrayDeque<String>();
            pending.add(i);
            while (!pending.isEmpty()) {
                String item = pending.removeLast();
                if (found.add(item)) pending.addAll(children(item, model.held.best().get(item), false));
            }
            return found;
        });
    }
}
