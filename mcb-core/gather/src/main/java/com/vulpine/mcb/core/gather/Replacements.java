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
 * and the work itself wants more than the replacement takes of at most one item of it. On hand is what
 * can be made of the stock over what the wants keep ({@link HeldStock}), what the plan's other crafts use and what the
 * replacements before it take: held ingots or a held furnace need no iron or cobble mined. What a want keeps counts
 * toward that want, so the replacement's share comes on top of it. The mining of the material then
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
     * whether any of it is smelted, and what it uses up of the stock it is made from.
     */
    record Chain(Map<String, Integer> mined, int blocks, boolean smelts, Map<String, Integer> taken) {}

    /**
     * What the plan does before any replacement is planned.
     *
     * @param mined by tool kind, how many of each item
     * @param used what its crafts use up of the held stock
     */
    record Work(Map<String, Map<String, Integer>> mined, Map<String, Integer> used) {
        static final Work NONE = new Work(Map.of(), Map.of());
    }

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
     * @param work what is mined and used before any replacement is planned
     */
    static Replacements decide(CostModel model, Map<String, Integer> make, Set<String> targets,
                               Work work) {
        var materials = new LinkedHashMap<String, Builder>();
        var replaced = new LinkedHashSet<String>();
        var spoken = new HashMap<>(work.used());
        make.keySet().forEach(item -> {
            Tool tool = model.toolPolicy.tool(item);
            if (tool == null || !worn(model.inventory, tool)) return;
            replaced.add(item);
            var stock = spare(model, spoken);
            Chain chain = model.chain(tool, stock);
            Map<String, Integer> mines = work.mined().getOrDefault(tool.kind(), Map.of());
            var excess = new LinkedHashSet<String>();
            var matched = new LinkedHashSet<String>();
            chain.mined().forEach((mined, count) -> (mines.getOrDefault(mined, 0) > count ? excess : matched).add(mined));
            // One craft step makes all the copies, so all of it that is held goes to them.
            chain.taken().forEach((held, count) -> spoken.merge(held, count * make.get(item), Integer::sum));
            boolean supplies = chain.blocks() <= ToolPolicy.heldUses(model.inventory, tool) && excess.size() <= 1;
            if (supplies) {
                // Its own material is mined until it breaks, also when none of that is wanted for the new one. With all
                // of the new one at hand and other work that waits for it, a player makes it first and mines with that.
                var own = model.chain(tool, Map.of()).mined().keySet();
                if (!chain.mined().isEmpty() || own.containsAll(mines.keySet())) own.forEach(mined -> {
                    var material = materials.computeIfAbsent(mined, ignored -> new Builder());
                    material.unwaited.add(item);
                    if (excess.contains(mined)) material.after.addAll(matched);
                });
            } else {
                int copies = make.get(item);
                var whole = model.chainWithout(tool, Map.of()).mined();
                model.chainWithout(tool, stock).mined().forEach((mined, left) -> {
                    // What the body holds of it goes into the replacement first, and is counted when the item is mined.
                    int count = Math.min(whole.getOrDefault(mined, left), left + stock.getOrDefault(mined, 0));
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

    /** What is held and nobody has a claim on, but for tools: the material of new ones. */
    private static Map<String, Integer> spare(CostModel model, Map<String, Integer> spoken) {
        var spare = new HashMap<String, Integer>();
        model.inventory.counts().keySet().forEach(item -> {
            int left = model.free(item) - spoken.getOrDefault(item, 0);
            if (left > 0 && model.toolPolicy.tool(item) == null) spare.put(item, left);
        });
        return spare;
    }

    /** What the steps use up of what was held before them. */
    static Map<String, Integer> used(Stream<GatherStep> steps) {
        var net = new HashMap<String, Integer>();
        steps.forEach(step -> {
            switch (step) {
                case GatherStep.Craft craft -> {
                    craft.ingredients().forEach(in -> net.merge((String) in.get(0), (Integer) in.get(1), Integer::sum));
                    net.merge(craft.result(), -craft.resultCount(), Integer::sum);
                }
                case GatherStep.Smelt smelt -> {
                    net.merge(smelt.ingredient(), smelt.count(), Integer::sum);
                    net.merge(smelt.fuel(), smelt.fuelCount(), Integer::sum);
                    net.merge(smelt.result(), -smelt.resultCount(), Integer::sum);
                }
                case GatherStep.Transform transform -> {
                    net.merge(transform.input(), transform.count(), Integer::sum);
                    net.merge(transform.output(), -transform.resultCount(), Integer::sum);
                }
                case GatherStep.Gather mine -> net.merge(mine.item(), -mine.itemCount(), Integer::sum);
                case GatherStep.Hunt hunt -> net.merge(hunt.item(), -hunt.itemCount(), Integer::sum);
                case GatherStep.Shear shear -> net.merge(shear.item(), -shear.itemCount(), Integer::sum);
                case GatherStep.PlaceStation place -> {}
                case GatherStep.Equip gear -> {}
            }
        });
        net.values().removeIf(count -> count <= 0);
        return net;
    }

    /** What one more of {@code tool} takes, mined by a body that holds one and this {@code stock}. */
    static Chain chain(CostModel model, Tool tool, Map<String, Integer> stock) {
        return chain(model, tool, stock, NONE);
    }

    /** The same when the held one mines none of it, so the lesser tools that do are part of it. */
    static Chain chainWithout(CostModel model, Tool tool, Map<String, Integer> stock) {
        var bars = new HashMap<String, Material>();
        var bar = new Material(Set.of(tool.item()), Set.of(tool.item()), 0, false, Set.of());
        model.chain(tool, Map.of()).mined().keySet().forEach(item -> bars.put(item, bar));
        return chain(model, tool, stock, new Replacements(Set.of(), bars));
    }

    private static Chain chain(CostModel model, Tool tool, Map<String, Integer> stock, Replacements replacing) {
        var held = new HashMap<>(stock);
        held.put(tool.item(), 1);
        var bare = new CostModel(model.pack, new Inventory(held, model.inventory.freeSlots()), model.options);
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
        return new Chain(mined, blocks, one.smelts(), used(one.planned()));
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
