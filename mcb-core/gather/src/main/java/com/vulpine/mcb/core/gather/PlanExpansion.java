package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.gather.CostModel.Making;
import com.vulpine.mcb.core.gather.GatherPlanner.Missing;
import com.vulpine.mcb.core.gather.GatherSources.Block;
import com.vulpine.mcb.core.gather.ToolPolicy.Tool;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.SourceFacts.DepositKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.stream.Stream;

final class PlanExpansion {
    private final CostModel model;
    private final Replacements replacements;
    private final PlanGraph graph;
    private final Set<String> targets;
    private final Set<String> flexible;
    private final Map<String, Integer> need;
    private final Map<String, Integer> make;
    private final Map<String, Integer> have;
    private final Map<String, Set<String>> alternatives;
    private final Map<String, Integer> uses = new LinkedHashMap<>();
    private final Map<String, List<GatherStep>> steps = new LinkedHashMap<>();
    private final Map<String, Set<String>> dependencies = new LinkedHashMap<>();
    private final Set<Recipe.Station> stations = new HashSet<>();
    private final Set<String> expanded = new HashSet<>();
    /** The fuel planned to be taken from the crew's chests so far. */
    private final Map<String, Integer> burnt = new HashMap<>();
    /** The items something had to be got of, past what the body held of them. */
    final Set<String> demanded = new LinkedHashSet<>();
    final Map<String, Integer> surplus = new LinkedHashMap<>();
    final List<Missing> missing = new ArrayList<>();
    double cost;

    /**
     * Expands until the tools it plans cover the uses its work takes, and returns that expansion.
     *
     * @param fromStock draws on free stock to plan beyond those the cheapest sources give
     * @param replacing how the worn tools are replaced, from the copies to make and what is mined before any is made
     */
    static PlanExpansion settle(CostModel model, Map<String, Integer> targets, Map<String, Set<String>> groups,
                                Set<String> flexible, Map<String, Integer> ceilings,
                                Map<String, List<Making>> fromStock,
                                BiFunction<Map<String, Integer>, Replacements.Work, Replacements> replacing) {
        var tools = new LinkedHashMap<String, Integer>();
        var work = Replacements.Work.NONE;
        // Re-price after adding tool crafts. A plan that consumes all its spare uses needs another pass.
        for (int pass = 0; ; pass++) {
            var replacements = replacing.apply(tools, work);
            var graph = new PlanGraph(model, ceilings, replacements, fromStock);
            var expansion = new PlanExpansion(model, graph, targets, groups, flexible, tools, replacements);
            expansion.expand();
            // The first pass makes no tool, so what it mines and uses is the work's own.
            if (pass == 0) work = new Replacements.Work(expansion.work(), Replacements.used(expansion.planned()));
            var required = expansion.requiredTools();
            if (pass == 7 || required.entrySet().stream().allMatch(e -> e.getValue() <= tools.getOrDefault(e.getKey(), 0))) {
                return expansion;
            }
            required.forEach((item, count) -> tools.merge(item, count, Math::max));
        }
    }

    private PlanExpansion(CostModel model, PlanGraph graph, Map<String, Integer> targets,
                          Map<String, Set<String>> groups, Set<String> flexible, Map<String, Integer> make,
                          Replacements replacements) {
        this.model = model;
        this.replacements = replacements;
        this.graph = graph;
        this.targets = Set.copyOf(targets.keySet());
        this.flexible = flexible;
        this.need = new LinkedHashMap<>(targets);
        this.make = make;
        this.have = new HashMap<>(model.inventory.counts());
        model.stock.aside().forEach((item, count) -> have.merge(item, -count, Integer::sum));
        this.alternatives = new HashMap<>(groups);
        // A required tool count is NEW copies: the copies held are already counted in their uses left, and
        // must not also be taken against it, whichever way the tool's cycle with its own material is cut.
        // A tool also asked for (a spare of the kit) needs them on top of the copies held, which count toward
        // what was asked but not toward the work.
        make.forEach((item, count) -> {
            if (this.targets.contains(item)) {
                need.merge(item, model.inventory.count(item) + count, Math::max);
            } else {
                need.put(item, count);
                have.put(item, 0);
            }
        });
    }

    /** The ways to make {@code item} out of free stock that this expansion neither draws on nor gets it by. */
    List<Making> undrawn(String item) {
        return model.fromStock(item).stream().filter(making -> !(graph.selected.get(item) instanceof Making chosen
            && chosen.recipe().equals(making.recipe()))
            && graph.draws(item).stream().noneMatch(draw -> draw.recipe().equals(making.recipe()))).toList();
    }

    private void expand() {
        for (String item : graph.consumersFirst(need.keySet())) {
            int count = need.getOrDefault(item, 0);
            int taken = Math.min(have.getOrDefault(item, 0), count);
            have.merge(item, -taken, Integer::sum);
            expanded.add(item);
            int left = count - taken;
            if (left == 0) continue;
            demanded.add(item);
            var draws = draws(item, left);
            int rest = left - draws.stream().mapToInt(Draw::covers).sum();
            if (!draws.isEmpty()) {
                draw(item, draws, rest == 0 ? item : item + Scheduler.STOCK);
                if (rest == 0) continue;
            }
            var source = graph.selected.get(item);
            if (source == null) {
                missing.add(new Missing(item, model.reason(item)));
                continue;
            }
            var deps = dependencies.computeIfAbsent(item, ignored -> new HashSet<>());
            switch (source) {
                case CostModel.Mining mining -> mine(item, rest, taken, mining.block(), deps);
                case CostModel.Mob mob -> animal(item, rest, mob, deps);
                case CostModel.Conversion conversion -> transform(item, rest, conversion, deps);
                case Making making -> steps.put(item, List.of(make(item, rest, making, deps, false)));
            }
        }
    }

    /** One recipe worked on free stock: as often as {@code times}, for {@code covers} of what is wanted. */
    private record Draw(Making making, int times, int covers) {}

    /** The draws that go toward {@code n} of the item, each as far as the stock it takes lasts. */
    private List<Draw> draws(String item, int n) {
        var result = new ArrayList<Draw>();
        var taken = new HashMap<String, Integer>();
        int left = n;
        for (Making making : graph.draws(item)) {
            var recipe = making.recipe();
            var perCraft = new LinkedHashMap<String, Integer>();
            for (var input : recipe.inputs()) {
                String chosen = CostModel.pick(input, model.held.cost());
                if (model.free(chosen) > 0) perCraft.merge(chosen, input.count(), Integer::sum);
            }
            int times = Math.ceilDiv(left, recipe.count());
            for (var entry : perCraft.entrySet()) {
                times = Math.min(times, (available(entry.getKey()) - taken.getOrDefault(entry.getKey(), 0)) / entry.getValue());
            }
            if (perCraft.isEmpty() || times <= 0) continue;
            int uses = times;
            perCraft.forEach((input, count) -> taken.merge(input, count * uses, Integer::sum));
            int covers = Math.min(left, times * recipe.count());
            result.add(new Draw(making, times, covers));
            left -= covers;
        }
        return result;
    }

    private void draw(String item, List<Draw> draws, String key) {
        var deps = dependencies.computeIfAbsent(key, ignored -> new HashSet<>());
        var planned = new ArrayList<GatherStep>();
        for (Draw draw : draws) planned.add(make(item, draw.covers(), draw.making(), deps, true));
        steps.put(key, planned);
    }

    /** How much of the held {@code item} nothing has a claim on yet. */
    private int available(String item) {
        int stock = have.getOrDefault(item, 0);
        return expanded.contains(item) ? stock : Math.max(0, stock - need.getOrDefault(item, 0));
    }

    List<GatherStep.Gather> mining() {
        return planned().filter(GatherStep.Gather.class::isInstance)
            .map(GatherStep.Gather.class::cast).toList();
    }

    /** Every planned step, in no order. */
    Stream<GatherStep> planned() {
        return steps.values().stream().flatMap(List::stream);
    }

    boolean smelts() {
        return planned().anyMatch(GatherStep.Smelt.class::isInstance);
    }

    /** What is mined with each kind of tool, and how many. */
    private Map<String, Map<String, Integer>> work() {
        var result = new HashMap<String, Map<String, Integer>>();
        for (var step : mining()) {
            if (step.toolKind() != null) result.computeIfAbsent(step.toolKind(), ignored -> new HashMap<>())
                .merge(step.item(), step.itemCount(), Integer::sum);
        }
        return result;
    }

    /** The steps in the order they are done, each with what the replacement of worn tools asks of it. */
    List<GatherStep> ordered() {
        var held = new LinkedHashMap<String, List<GatherStep>>();
        steps.forEach((key, planned) -> held.put(key, holding(key, planned)));
        var ordered = Scheduler.order(held, dependencies, GatherStep::group);
        var placed = new HashSet<Recipe.Station>();
        List<GatherStep> result = new ArrayList<>();
        for (var step : ordered) {
            if (step instanceof GatherStep.Craft || step instanceof GatherStep.Smelt) {
                var station = Recipe.Station.valueOf(step.group().toUpperCase(java.util.Locale.ROOT));
                if (stations.contains(station) && placed.add(station)) result.add(new GatherStep.PlaceStation(step.group()));
            }
            result.add(step);
        }
        return result;
    }

    /** The steps planned under {@code key}, an item or the rest of one, with the hold on the last: the work itself. */
    private List<GatherStep> holding(String key, List<GatherStep> planned) {
        var step = planned.getLast();
        String tool = planned.getFirst() instanceof GatherStep.Equip gear ? gear.item() : null;
        var material = replacements.of(Scheduler.item(key));
        // A tool it is planned with after all, no other getting the block, is not barred from it.
        var barred = step instanceof GatherStep.Gather
            ? material.barred().stream().filter(item -> !item.equals(tool)).sorted().toList() : List.<String>of();
        String awaits = tool != null && replacements.replaces(tool) && waits(key, tool, material) ? tool : null;
        var hold = new GatherStep.Hold(awaits, barred);
        if (hold.equals(GatherStep.Hold.NONE)) return planned;
        var result = new ArrayList<>(planned);
        result.set(result.size() - 1, step.with(hold));
        return result;
    }

    /**
     * Whether the step comes after the replacement of the tool it wears: after its craft, or after the material the
     * plan mines before it. Never for a step the craft or that material itself comes after.
     */
    private boolean waits(String key, String tool, Replacements.Material material) {
        if (dependencies.getOrDefault(key, Set.of()).contains(tool) && !Scheduler.needs(tool, dependencies).contains(key)) {
            return true;
        }
        return material.after().stream().anyMatch(earlier ->
            Scheduler.keys(earlier).anyMatch(steps::containsKey) && !Scheduler.needs(earlier, dependencies).contains(key));
    }

    private Map<String, Integer> requiredTools() {
        var result = new LinkedHashMap<String, Integer>();
        uses.forEach((item, count) -> {
            int copies = copies(model.toolPolicy.tool(item), count);
            if (copies > 0) result.put(item, copies);
        });
        return result;
    }

    /** The new copies {@code count} uses take; none of a held tool no more of which can be had, which does what it can. */
    private int copies(Tool tool, int count) {
        if (model.options.unreplaceable().contains(tool.item()) && model.inventory.count(tool.item()) > 0) return 0;
        return Math.max(0, Math.ceilDiv(count - ToolPolicy.heldUses(model.inventory, tool), tool.durability()));
    }

    private void use(Tool tool, int count, Set<String> deps) {
        uses.merge(tool.item(), count, Integer::sum);
        if (!targets.contains(tool.item())) have.put(tool.item(), 0);
        deps.add(tool.item());
    }

    /**
     * {@code held} is the stock of {@code item} the body already has toward this need. It goes into the proposed tool's
     * own material first, so a body holding cobble makes its stone pickaxe at once and needs no lesser tool to mine
     * the material for it.
     */
    private void mine(String item, int n, int held, Block block, Set<String> deps) {
        var material = replacements.of(item);
        if (!material.barred().isEmpty()) {
            // The share of the tools that cannot supply their replacement is another tool's; the work's own rest waits for it.
            int share = material.asked() ? Math.clamp(material.share() - held, 0, n) : n;
            Tool replaced = model.toolPolicy.tool(material.barred().iterator().next());
            split(item, n, share, block, replaced, material.barred(), deps);
            return;
        }
        Tool proposed = graph.proposedCeiling(block);
        int bootstrap = bootstrap(item, block, proposed);
        if (bootstrap > 0) bootstrap = Math.max(0, bootstrap - held);
        split(item, n, bootstrap < 0 ? n : bootstrap, block, proposed, Set.of(), deps);
    }

    /** Mines {@code first} of the {@code n} with a tool not {@code barred}, and the rest with {@code later} once it is made. */
    private void split(String item, int n, int first, Block block, Tool later, Set<String> barred, Set<String> deps) {
        if (first >= n) {
            minePart(item, n, block, barred, deps);
            return;
        }
        if (first > 0) minePart(item, first, block, barred, deps);
        int rest = n - first;
        int count = CostModel.units(rest, block.yield()) + block.margin();
        var restDeps = new HashSet<String>();
        use(later, count, restDeps);
        String key = item + Scheduler.REST;
        dependencies.put(key, restDeps);
        cost += count * CostModel.blockCost(block, later);
        steps.put(key, List.of(new GatherStep.Equip(later.item()), miningStep(item, rest, block, count, later)));
    }

    private int bootstrap(String item, Block block, Tool proposed) {
        if (proposed == null || model.inventory.has(proposed.item(), 1) || !graph.upstream(proposed).contains(item)) return -1;
        for (Recipe recipe : model.sources.recipes.getOrDefault(proposed.item(), List.of())) {
            if (recipe.cookTicks() != 0) continue;
            int material = recipe.inputs().stream().filter(in -> in.options().contains(item)).mapToInt(Recipe.Ingredient::count).sum();
            // Every copy the plan crafts, those asked for among them, comes out of the one craft step.
            if (material > 0) return material * need.getOrDefault(proposed.item(), 0);
        }
        return -1;
    }

    private void minePart(String item, int n, Block block, Set<String> barred, Set<String> deps) {
        int count = CostModel.units(n, block.yield()) + block.margin();
        Tool bestTool = null;
        double bestCost = CostModel.INF;
        var choices = model.miningTools(block, model.held.cost(), graph.miningCeiling(block, item), graph.barred(item));
        var allowed = choices.stream().filter(tool -> tool == null || !barred.contains(tool.item())).toList();
        // With no other tool that gets this block, the barred one mines what it can.
        for (Tool tool : allowed.isEmpty() ? choices : allowed) {
            double price = count * CostModel.blockCost(block, tool);
            if (tool != null) {
                int before = uses.getOrDefault(tool.item(), 0);
                int added = copies(tool, before + count) - copies(tool, before);
                if (added > 0) price += added * CostModel.price(model.held.cost(), tool.item());
            }
            if (price < bestCost) {
                bestTool = tool;
                bestCost = price;
            }
        }
        if (!Double.isFinite(bestCost)) {
            missing.add(new Missing(item, model.reason(item)));
            return;
        }
        surplus(item, (int) (count * block.yield() + CostModel.EPS) - n);
        cost += count * CostModel.blockCost(block, bestTool);
        var step = miningStep(item, n, block, count, bestTool);
        if (bestTool == null) {
            steps.put(item, List.of(step));
        } else {
            use(bestTool, count, deps);
            var material = replacements.of(item);
            deps.removeAll(material.unwaited());
            deps.addAll(material.after());
            steps.put(item, List.of(new GatherStep.Equip(bestTool.item()), step));
        }
    }

    private GatherStep.Gather miningStep(String item, int n, Block block, int count, Tool tool) {
        var standIns = new ArrayList<List<String>>();
        // The same ore in deepslate gives the same: deep down there is no other. So does grass, which lies over the dirt.
        boolean ground = GatherSources.ground(model.pack, block.block());
        if (block.deposit() == DepositKind.VEIN || ground) {
            for (Block twin : model.sources.blocks.getOrDefault(item, List.of())) {
                if ((ground ? GatherSources.ground(model.pack, twin.block()) : twin.deposit() == DepositKind.VEIN) && !twin.block().equals(block.block())
                    && java.util.Objects.equals(twin.kind(), block.kind()) && twin.rank() <= block.rank()) standIns.add(List.of(item, twin.block()));
            }
        }
        if (!targets.contains(item) || flexible.contains(item)) {
            for (String alt : new TreeSet<>(alternatives.getOrDefault(item, Set.of()))) {
                if (alt.equals(item)) continue;
                for (Block option : model.sources.blocks.getOrDefault(alt, List.of())) {
                    if (java.util.Objects.equals(option.kind(), block.kind()) && option.rank() <= block.rank() && !option.required()
                        // Nobody cuts a farmer's beetroots because poppies are asked for.
                        && !GatherSources.field(model.pack, option.block())) {
                        standIns.add(List.of(alt, option.block()));
                        break;
                    }
                }
            }
        }
        return new GatherStep.Gather(block.block(), count, tool == null ? null : block.kind(),
            model.pack.drops().tier(block.rank()), item, n, block.margin(), block.yield(), standIns);
    }

    private void animal(String item, int n, CostModel.Mob source, Set<String> deps) {
        var animal = source.animal();
        var loot = animal.loot();
        int margin = GatherSources.margin(loot);
        int count = CostModel.units(n, loot.expected()) + margin;
        surplus(item, (int) (count * loot.expected() + CostModel.EPS) - n);
        cost += count * model.animalCost(animal);
        if (source.tool() == null) {
            var hunt = new GatherStep.Hunt(animal.type(), count, item, n, model.weapon, loot.expected(), margin);
            steps.put(item, model.weapon == null ? List.of(hunt) : List.of(new GatherStep.Equip(model.weapon), hunt));
        } else {
            use(source.tool(), count, deps);
            steps.put(item, List.of(new GatherStep.Equip(source.tool().item()),
                new GatherStep.Shear(animal.type(), count, item, n, loot.expected(), margin)));
        }
    }

    private void transform(String item, int n, CostModel.Conversion source, Set<String> deps) {
        var transform = source.transform();
        Tool tool = graph.transformTool(source, item);
        int times = Math.ceilDiv(n, transform.count());
        int output = times * transform.count();
        surplus(item, output - n);
        addNeed(transform.input(), times, deps);
        use(tool, times, deps);
        cost += times * CostModel.TRANSFORM_TICKS;
        steps.put(item, List.of(new GatherStep.Equip(tool.item()), new GatherStep.Transform(
            transform.id(), times, transform.input(), item, tool.kind(), output)));
    }

    /** The craft or smelt that gets {@code n} of the item, as a draw on free stock or as its source. */
    private GatherStep make(String item, int n, Making source, Set<String> deps, boolean draw) {
        var recipe = source.recipe();
        int times = Math.ceilDiv(n, recipe.count());
        int output = times * recipe.count();
        surplus(item, output - n);
        Map<String, Integer> used = new LinkedHashMap<>();
        for (int slot = 0; slot < recipe.inputs().size(); slot++) {
            var input = recipe.inputs().get(slot);
            int count = input.count() * times;
            // A draw takes the stock it was planned on; a source takes the option cheapest for all it needs.
            String chosen = draw ? CostModel.pick(input, model.held.cost()) : pick(input, count);
            alternatives.put(chosen, standIns(recipe, slot, input, chosen));
            // Stock past its turn in the expansion has nothing left to ask for: a draw takes it as it is.
            if (draw && model.free(chosen) > 0 && expanded.contains(chosen)) {
                have.merge(chosen, -count, Integer::sum);
            } else {
                addNeed(chosen, count, deps);
            }
            used.merge(chosen, count, Integer::sum);
        }
        if (!model.hasStation(recipe.station())) {
            String station = recipe.station().block();
            if (stations.add(recipe.station())) {
                cost += CostModel.PLACE_TICKS;
                addNeed(station, 1, deps);
            } else {
                deps.add(station);
            }
        }
        String station = CostModel.stationName(recipe.station());
        if (source.fuel() == null) {
            cost += times * CostModel.CRAFT_TICKS;
            return GatherStep.Craft.of(recipe.id(), times, station, item, used, output);
        }
        int ticks = times * recipe.cookTicks();
        var fuel = fuel(item, ticks, source.fuel());
        int count = Math.ceilDiv(ticks, fuel.ticks());
        addNeed(fuel.item(), count, deps);
        cost += times * (CostModel.CRAFT_TICKS + recipe.cookTicks() * 0.25);
        return new GatherStep.Smelt(recipe.id(), times, fuel.item(), count, station,
            item, used.keySet().iterator().next(), output);
    }

    /**
     * The option of the slot that gets {@code count} cheapest, as a player chooses: a held stack too short for the
     * count is worth its cheap part only, and the rest is priced as more of it is got.
     */
    private String pick(Recipe.Ingredient input, int count) {
        String cheapest = CostModel.pick(input, model.held.cost());
        String bulk = model.pickInBulk(input);
        if (bulk.equals(cheapest) || available(cheapest) >= count) return cheapest;
        return priceFor(bulk, count) < priceFor(cheapest, count) - CostModel.EPS ? bulk : cheapest;
    }

    private double priceFor(String item, int count) {
        int stock = Math.min(count, available(item));
        return stock * CostModel.HELD + (count - stock) * model.beyondStock(item);
    }

    private Set<String> standIns(Recipe recipe, int slot, Recipe.Ingredient input, String chosen) {
        var group = new HashSet<>(input.options());
        List<Integer> shape = recipe.inputs().stream().map(Recipe.Ingredient::count).toList();
        for (String alt : alternatives.getOrDefault(recipe.output(), Set.of())) {
            for (Recipe other : model.sources.recipes.getOrDefault(alt, List.of())) {
                if (other.station() == recipe.station() && other.count() == recipe.count()
                    && shape.equals(other.inputs().stream().map(Recipe.Ingredient::count).toList())) {
                    group.addAll(other.inputs().get(slot).options());
                }
            }
        }
        var earlier = alternatives.get(chosen);
        if (earlier != null && !earlier.isEmpty()) group.retainAll(earlier);
        return group;
    }

    private CostModel.Fuel fuel(String output, int ticks, CostModel.Fuel fallback) {
        var best = fallback;
        double price = CostModel.INF;
        for (var fuel : model.expansionFuels) {
            if (fuel.item().equals(output) || graph.barred(output).contains(fuel.item())) continue;
            int units = Math.ceilDiv(ticks, fuel.ticks());
            int held = Math.min(units, available(fuel.item()));
            // A fuel past its turn in the expansion can only be burnt from what is left of it.
            if (held < units && expanded.contains(fuel.item())) continue;
            int kept = Math.min(units - held, storedLeft(fuel.item()));
            double candidate = held * CostModel.HELD + kept * CostModel.STORED;
            if (held + kept < units) candidate += (units - held - kept) * CostModel.price(model.fresh.cost(), fuel.item());
            if (candidate < price) {
                price = candidate;
                best = fuel;
            }
        }
        // What one smelt is to burn from the chests is not there for the next.
        int units = Math.ceilDiv(ticks, best.ticks());
        int fromChest = Math.min(units - Math.min(units, available(best.item())), storedLeft(best.item()));
        if (fromChest > 0) burnt.merge(best.item(), fromChest, Integer::sum);
        return best;
    }

    /** What the crew's chests still spare of {@code item} once the fuel planned from them is taken. */
    private int storedLeft(String item) {
        return Math.max(0, model.stored(item) - burnt.getOrDefault(item, 0));
    }

    private void addNeed(String item, int count, Set<String> deps) {
        deps.add(item);
        if (!expanded.contains(item)) {
            need.merge(item, count, Integer::sum);
            return;
        }
        // Demand that arrives after the item's turn is met from what is left, or not at all, but never lost.
        int covered = Math.min(have.getOrDefault(item, 0), count);
        have.merge(item, -covered, Integer::sum);
        if (covered < count) missing.add(new Missing(item, "no source"));
    }

    private void surplus(String item, int count) {
        if (count > 0) surplus.merge(item, count, Integer::sum);
    }
}
