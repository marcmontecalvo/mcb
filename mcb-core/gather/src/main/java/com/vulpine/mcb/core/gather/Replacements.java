package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.gather.ToolPolicy.Tool;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * When a worn tool the body holds is replaced, for work that needs more uses than it has left. The material of a
 * replacement is what is mined with the tool's own kind to make it (cobble for a stone pickaxe; furnace cobble and raw
 * iron for an iron one); inputs such as sticks need no such tool and can be got at any time.
 *
 * <p>The held tool <em>supplies</em> its replacement when the material is on hand, or when the uses left cover mining it
 * and the work itself wants more than the replacement takes of at most one item of it. Material is on hand when it is
 * held over what the wants keep ({@link HeldStock}) and what the replacements found on hand before it take; what a
 * want keeps counts toward that want, so the replacement's share comes on top of it. The mining of the material then
 * does not wait for the replacement, so it counts the replacement's share with what the work wants, while other mining
 * does. Material the work wants more of than the replacement takes is mined after the rest of the replacement's. A tool
 * whose work is its own material alone is therefore used until it breaks, and the re-plan crafts the new one.
 *
 * <p>Otherwise the held tool cannot supply it: the material, with what any lesser tool for it takes, is mined without
 * that tool, and the work's own mining waits for the replacement. That includes more of a material the plan is asked
 * for: only the replacement's share of it comes first.
 *
 * <p>A replacement that smelts could burn a fuel that is mined with the same kind of tool (coal, for a pickaxe). Such
 * a fuel's mining never waits for the replacement it may be needed to make.
 *
 * <p>The plan's steps carry this to the body ({@link GatherStep.Hold}): work that waits is not started while the plan
 * says it does, whatever else of the plan cannot be done, and a barred tool is not worn.
 */
final class Replacements {
    /**
     * What a replacement takes: what is mined with its own kind of tool (items by id, and the blocks broken for them),
     * and whether any of it is smelted.
     */
    record Chain(Map<String, Integer> mined, int blocks, boolean smelts) {}

    /**
     * How one mined item is part of replacements.
     *
     * @param unwaited tools whose replacement takes this item, so its mining does not wait for them
     * @param barred tools that may not mine it: only {@code share} of it when the plan is asked for the item, so that
     *     the rest can wait for the replacement; otherwise all of it, since what is made from it takes it whole
     * @param share how much of it the barred tools' replacements take
     * @param asked whether the plan is asked for this item itself
     * @param after material the work wants no more of than the replacement takes, to be mined before this item
     */
    record Material(Set<String> unwaited, Set<String> barred, int share, boolean asked, Set<String> after) {
        static final Material NONE = new Material(Set.of(), Set.of(), 0, false, Set.of());
    }

    static final Replacements NONE = new Replacements(Set.of(), Map.of());

    private final Set<String> tools;
    private final Map<String, Material> materials;

    private Replacements(Set<String> tools, Map<String, Material> materials) {
        this.tools = tools;
        this.materials = materials;
    }

    Material of(String item) {
        return materials.getOrDefault(item, Material.NONE);
    }

    /** Whether the held, worn {@code tool} is being replaced. */
    boolean replaces(String tool) {
        return tools.contains(tool);
    }

    /**
     * @param make the new copies of each tool the plan must craft
     * @param targets what the plan is asked for
     * @param work what is mined before any replacement is planned: by tool kind, how many of each item
     */
    static Replacements decide(CostModel model, Map<String, Integer> make, Set<String> targets,
                               Map<String, Map<String, Integer>> work) {
        var materials = new LinkedHashMap<String, Builder>();
        var replaced = new LinkedHashSet<String>();
        var spoken = new HashMap<String, Integer>();
        make.keySet().forEach(item -> {
            Tool tool = model.toolPolicy.tool(item);
            if (tool == null || !worn(model.inventory, tool)) return;
            replaced.add(item);
            Chain chain = model.chain(tool);
            Map<String, Integer> mines = work.getOrDefault(tool.kind(), Map.of());
            var excess = new LinkedHashSet<String>();
            var matched = new LinkedHashSet<String>();
            chain.mined().forEach((mined, count) -> (mines.getOrDefault(mined, 0) > count ? excess : matched).add(mined));
            boolean onHand = chain.mined().entrySet().stream()
                .allMatch(e -> model.free(e.getKey()) - spoken.getOrDefault(e.getKey(), 0) >= e.getValue());
            // One craft step makes all the copies, so all of it that is held goes to them.
            if (onHand) chain.mined().forEach((mined, count) -> spoken.merge(mined, count * make.get(item), Integer::sum));
            boolean supplies = onHand || chain.blocks() <= ToolPolicy.heldUses(model.inventory, tool) && excess.size() <= 1;
            if (supplies) {
                chain.mined().keySet().forEach(mined -> {
                    var material = materials.computeIfAbsent(mined, ignored -> new Builder());
                    material.unwaited.add(item);
                    if (excess.contains(mined)) material.after.addAll(matched);
                });
            } else {
                int copies = make.get(item);
                model.chainWithout(tool).mined().forEach((mined, count) -> {
                    var material = materials.computeIfAbsent(mined, ignored -> new Builder());
                    material.asked |= targets.contains(mined);
                    material.unwaited.add(item);
                    material.barred.add(item);
                    // One craft step makes all the copies, so all their material comes before it.
                    material.share += count * copies;
                });
            }
            if (chain.smelts()) fuels(model, tool).forEach(fuel -> {
                if (chain.mined().containsKey(fuel)) return;
                var material = materials.computeIfAbsent(fuel, ignored -> new Builder());
                material.unwaited.add(item);
                if (!supplies) material.barred.add(item);
            });
        });
        if (replaced.isEmpty()) return NONE;
        var built = new HashMap<String, Material>();
        materials.forEach((item, b) -> built.put(item, new Material(b.unwaited, b.barred, b.share, b.asked, b.after)));
        return new Replacements(replaced, built);
    }

    /** The fuels mined with the tool's kind. */
    private static Stream<String> fuels(CostModel model, Tool tool) {
        return model.expansionFuels.stream().map(CostModel.Fuel::item)
            .filter(item -> model.sources.blocks.getOrDefault(item, List.of()).stream()
                .anyMatch(block -> tool.kind().equals(block.kind())));
    }

    /** What one more of {@code tool} takes, mined by a body that holds one and nothing else. */
    static Chain chain(CostModel model, Tool tool) {
        return chain(model, tool, NONE);
    }

    /** The same when the held one mines none of it, so the lesser tools that do are part of it. */
    static Chain chainWithout(CostModel model, Tool tool) {
        var bars = new HashMap<String, Material>();
        var bar = new Material(Set.of(tool.item()), Set.of(tool.item()), 0, false, Set.of());
        model.chain(tool).mined().keySet().forEach(item -> bars.put(item, bar));
        return chain(model, tool, new Replacements(Set.of(), bars));
    }

    private static Chain chain(CostModel model, Tool tool, Replacements replacing) {
        var bare = new CostModel(model.pack, new Inventory(Map.of(tool.item(), 1), model.inventory.freeSlots()), model.options);
        var one = PlanExpansion.settle(bare, Map.of(tool.item(), 2), Map.of(), Set.of(), Map.of(), Map.of(),
            (make, work) -> replacing);
        var mined = new LinkedHashMap<String, Integer>();
        int blocks = 0;
        for (GatherStep.Gather step : one.mining()) {
            // Material barred to the tool is still the replacement's when the bare hand, of no kind, is what mines it.
            if (!tool.kind().equals(step.toolKind()) && !replacing.of(step.item()).barred().contains(tool.item())) continue;
            mined.merge(step.item(), step.itemCount(), Integer::sum);
            blocks += step.count();
        }
        return new Chain(mined, blocks, one.smelts());
    }

    private static boolean worn(Inventory inventory, Tool tool) {
        return inventory.has(tool.item(), 1)
            && ToolPolicy.heldUses(inventory, tool) < inventory.count(tool.item()) * tool.durability();
    }

    private static final class Builder {
        final Set<String> unwaited = new LinkedHashSet<>();
        final Set<String> barred = new LinkedHashSet<>();
        final Set<String> after = new LinkedHashSet<>();
        int share;
        boolean asked;
    }
}
