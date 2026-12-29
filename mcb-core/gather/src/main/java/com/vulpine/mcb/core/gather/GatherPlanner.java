package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe.Station;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

public final class GatherPlanner {
    private static final String TABLE = "minecraft:crafting_table";
    private static final String LOG = "minecraft:oak_log";
    private static final String STONE_PICKAXE = "minecraft:stone_pickaxe";
    private static final String WOODEN_SHOVEL = "minecraft:wooden_shovel";
    private static final List<String> ADVANCED = List.of("minecraft:iron_pickaxe", "minecraft:diamond_pickaxe", "minecraft:netherite_pickaxe");
    private static final Map<String, Double> PREFER = Map.of(LOG, 0.9, "minecraft:sand", 0.9);

    public record Kit(int sparePickaxes, int carryLogs) {
        public Kit {
            if (sparePickaxes < 0 || carryLogs < 0) throw new IllegalArgumentException("negative kit quantity");
        }
    }

    /**
     * @param unreplaceable tools no more of which can be had for now: one the body holds is worn out on the work, and no
     *     copy of it is planned while it lasts
     * @param stored what the crew's chests can spare the body (item -> count): dearer than what it holds, as it is
     *     walked to, and far cheaper than what is still to be got; ore whose product is stored takes no kit
     */
    public record Options(Set<Station> stations, Set<String> known, Map<String, Double> prefer,
                          int foodPoints, boolean starterTools, Kit kit, Set<String> unreplaceable,
                          Map<String, Integer> stored) {
        public static final Options DEFAULT = new Options(Set.of(), Set.of(), null, 0, false, null);

        public Options(Set<Station> stations, Set<String> known, Map<String, Double> prefer,
                       int foodPoints, boolean starterTools, Kit kit) {
            this(stations, known, prefer, foodPoints, starterTools, kit, Set.of());
        }

        public Options(Set<Station> stations, Set<String> known, Map<String, Double> prefer,
                       int foodPoints, boolean starterTools, Kit kit, Set<String> unreplaceable) {
            this(stations, known, prefer, foodPoints, starterTools, kit, unreplaceable, Map.of());
        }

        public Options {
            stations = Set.copyOf(stations);
            known = Set.copyOf(known);
            unreplaceable = Set.copyOf(unreplaceable);
            stored = Map.copyOf(stored);
            if (stored.values().stream().anyMatch(n -> n < 0)) throw new IllegalArgumentException("negative stored count");
            prefer = prefer == null ? PREFER : Map.copyOf(prefer);
            if (prefer.values().stream().anyMatch(p -> !Double.isFinite(p) || p <= 0)) {
                throw new IllegalArgumentException("preferences must be positive and finite");
            }
            if (foodPoints < 0) throw new IllegalArgumentException("negative food points");
        }
    }

    public record Missing(String item, String reason) {}
    public record Plan(List<GatherStep> steps, List<Missing> missing, double cost, Map<String, Integer> surplus) {
        public Plan {
            steps = List.copyOf(steps);
            missing = List.copyOf(missing);
            surplus = Map.copyOf(surplus);
        }
    }

    private record Expanded(PlanExpansion expansion, List<GatherStep> steps) {}

    private final GamePack pack;
    private final Set<String> game = new LinkedHashSet<>();
    private final Set<String> fields = new LinkedHashSet<>();

    public GatherPlanner(GamePack pack) {
        this.pack = Objects.requireNonNull(pack);
        var sources = new GatherSources(pack, Set.of());
        for (String food : pack.items().foods()) {
            sources.animals.getOrDefault(food, List.of()).forEach(animal -> game.add(animal.type()));
        }
        pack.sources().keySet().stream().filter(block -> GatherSources.field(pack, block)).forEach(fields::add);
    }

    public Plan plan(Map<String, Integer> wishes, Inventory inventory, Options options) {
        var named = new LinkedHashMap<String, Integer>();
        wishes.forEach((item, count) -> {
            if (count > 0 && !item.startsWith("#")) named.merge(item, count, Math::max);
        });
        var opening = new CostModel(pack, inventory, options, HeldStock.of(named, List.of(), inventory));
        var missing = new ArrayList<Missing>();
        Map<String, Integer> grouped = new LinkedHashMap<>();
        Map<String, Set<String>> groups = new LinkedHashMap<>();
        var quotas = new ArrayList<HeldStock.Quota>();
        wishes.forEach((item, count) -> {
            if (count <= 0) return;
            if (item.startsWith("#")) group(item, count, opening, grouped, groups, quotas, missing);
            else grouped.merge(item, count, Math::max);
        });
        Map<String, Integer> wants = options.starterTools() && grouped.containsKey(STONE_PICKAXE)
            ? withStarter(grouped, inventory) : grouped;
        Missing food = options.foodPoints() > 0 ? addFood(wants, opening) : null;
        var model = new CostModel(pack, inventory, options, HeldStock.of(wants, quotas, inventory));
        Expanded expanded = bestExpansion(model, wants, groups, groups.keySet());
        if (options.kit() != null) {
            var kit = kitTargets(wants, expanded.steps(), inventory, options.stored(), options.kit(), model.toolPolicy);
            if (!kit.isEmpty()) {
                var flex = new LinkedHashSet<>(kit.keySet());
                flex.removeAll(wants.keySet());
                flex.addAll(groups.keySet());
                kit.forEach((item, count) -> wants.merge(item, count, Math::max));
                var kitted = new CostModel(pack, inventory, options, HeldStock.of(wants, quotas, inventory));
                expanded = bestExpansion(kitted, wants, groups, flex);
            }
        }
        missing.addAll(expanded.expansion().missing);
        if (food != null) missing.add(food);
        List<GatherStep> steps = options.starterTools() ? starterFirst(expanded.steps()) : expanded.steps();
        return new Plan(steps, missing, expanded.expansion().cost, expanded.expansion().surplus);
    }

    public List<String> members(String wanted) {
        return wanted.startsWith("#") ? pack.tag(wanted) : List.of(wanted);
    }

    private void group(String item, int count, CostModel model, Map<String, Integer> wants,
                       Map<String, Set<String>> groups, List<HeldStock.Quota> quotas, List<Missing> missing) {
        var members = members(item);
        quotas.add(new HeldStock.Quota(members, count));
        int left = count - members.stream().mapToInt(model.inventory::count).sum();
        if (left <= 0) return;
        var reachable = members.stream().filter(model.held.cost()::containsKey).toList();
        if (reachable.isEmpty()) {
            missing.add(new Missing(item, "no member of this group can be got"));
            return;
        }
        var seen = reachable.stream().filter(i -> model.sources.blocks.getOrDefault(i, List.of()).stream()
            .anyMatch(GatherSources.Block::known)).toList();
        String choice = (seen.isEmpty() ? reachable : seen).stream().min(Comparator
            .comparingDouble((String i) -> model.held.cost().get(i))
            .thenComparingDouble(i -> model.options.prefer().getOrDefault(i, 1.0))
            .thenComparing(Comparator.naturalOrder())).orElseThrow();
        wants.merge(choice, model.inventory.count(choice) + left, Math::max);
        groups.put(choice, Set.copyOf(members));
    }

    static Map<String, Integer> withStarter(Map<String, Integer> wants, Inventory inv) {
        var goals = new LinkedHashMap<String, Integer>();
        for (String tool : List.of("minecraft:stone_axe", "minecraft:stone_shovel")) {
            if (!inv.has(tool, 1)) goals.put(tool, 1);
        }
        if (!inv.has(WOODEN_SHOVEL, 1) && ADVANCED.stream().noneMatch(item -> inv.has(item, 1))) goals.put(WOODEN_SHOVEL, 1);
        goals.putAll(wants);
        return goals;
    }

    /**
     * Brings the wooden shovel's craft forward to before the first stone is mined, as a player would make it, but no
     * sooner than its table stands and its ingredients are made: never later than where the expansion put it.
     */
    static List<GatherStep> starterFirst(List<GatherStep> tasks) {
        var rest = new ArrayList<GatherStep>();
        GatherStep.Craft shovel = null;
        int planned = -1;
        for (var task : tasks) {
            if (shovel == null && task instanceof GatherStep.Craft craft && craft.recipeId().equals(WOODEN_SHOVEL)) {
                shovel = craft;
                planned = rest.size();
            } else {
                rest.add(task);
            }
        }
        if (shovel == null) return rest;
        int index = 0;
        while (index < planned && !(rest.get(index) instanceof GatherStep.Gather mine
            && mine.item().equals("minecraft:cobblestone"))) index++;
        for (int i = index; i < planned; i++) if (readies(rest.get(i), shovel)) index = i + 1;
        rest.add(index, shovel);
        return rest;
    }

    /** Whether the step gets something the craft takes: an ingredient, or the station it is made at. */
    private static boolean readies(GatherStep step, GatherStep.Craft craft) {
        String got = switch (step) {
            case GatherStep.PlaceStation place -> place.kind();
            case GatherStep.Craft made -> made.result();
            case GatherStep.Gather mine -> mine.item();
            case GatherStep.Hunt hunt -> hunt.item();
            case GatherStep.Shear shear -> shear.item();
            case GatherStep.Smelt smelt -> smelt.result();
            case GatherStep.Transform transform -> transform.output();
            case GatherStep.Equip ignored -> null;
        };
        if (got == null) return false;
        if (step instanceof GatherStep.PlaceStation) return got.equals(craft.station());
        return craft.ingredients().stream().anyMatch(in -> got.equals(in.get(0)));
    }

    /**
     * What a body sets out to mine ore with: a table, spare pickaxes and logs. Ore whose part of the plan the crew's
     * chests cover (its own drop, or what it is made into, see {@link PlanStock#load}) is not mined, and takes none.
     */
    static Map<String, Integer> kitTargets(Map<String, Integer> wants, List<GatherStep> steps, Inventory inventory,
                                           Map<String, Integer> stored, Kit options, ToolPolicy policy) {
        Set<String> lacking = stored.isEmpty() ? null : lacking(wants, steps, inventory, stored);
        int rank = steps.stream().filter(GatherStep.Gather.class::isInstance).map(GatherStep.Gather.class::cast)
            .filter(s -> s.block().endsWith("_ore") && (lacking == null || lacking.contains(s.item())))
            .mapToInt(s -> ToolPolicy.rank(s.minTier())).max().orElse(-1);
        if (rank < 0) return Map.of();
        var targets = new LinkedHashMap<String, Integer>();
        targets.put(TABLE, 1);
        String pick = policy.pickaxeFor(rank);
        if (pick != null) {
            int others = inventory.counts().entrySet().stream().filter(e -> {
                var tool = policy.tool(e.getKey());
                return tool != null && tool.kind().equals("pickaxe") && !e.getKey().equals(pick) && tool.rank() >= rank;
            }).mapToInt(Map.Entry::getValue).sum();
            if (options.sparePickaxes() > others) targets.put(pick, options.sparePickaxes() - others);
        }
        if (options.carryLogs() > 0) {
            var logs = inventory.counts().entrySet().stream().filter(e -> e.getKey().endsWith("_log")).toList();
            String preferred = logs.stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(LOG);
            int other = logs.stream().filter(e -> !e.getKey().equals(preferred)).mapToInt(Map.Entry::getValue).sum();
            targets.put(preferred, Math.max(0, options.carryLogs() - other));
        }
        return targets;
    }

    /** The items the plan still has to get once the body takes what the chests spare it. */
    private static Set<String> lacking(Map<String, Integer> wants, List<GatherStep> steps, Inventory inventory,
                                       Map<String, Integer> stored) {
        var have = new LinkedHashMap<>(inventory.counts());
        PlanStock.load(wants, steps, inventory.counts(), stored).forEach((item, n) -> have.merge(item, n, Integer::sum));
        var lacking = new HashSet<String>();
        PlanStock.missing(wants, steps, have).forEach(tier -> lacking.addAll(tier.keySet()));
        return lacking;
    }

    static int foodNeeded(double estimatedTicks, double currentFood) {
        return Math.max(0, (int) Math.ceil(estimatedTicks / 80 - Math.max(0, currentFood - 6) - CostModel.EPS));
    }

    private Missing addFood(Map<String, Integer> wants, CostModel model) {
        var items = pack.items();
        if (items.foods().isEmpty()) return new Missing("food", "no food table");
        int held = model.inventory.counts().entrySet().stream().mapToInt(e -> items.nutrition(e.getKey()) * e.getValue()).sum();
        int points = model.options.foodPoints() - held;
        if (points <= 0) return null;
        String food = foods(model).findFirst().orElse(null);
        if (food == null) return new Missing("food", "no food source");
        wants.merge(food, model.inventory.count(food) + Math.ceilDiv(points, items.nutrition(food)), Integer::sum);
        return null;
    }

    /** The animals that give food, whether raw or for the furnace. */
    Set<String> game() { return game; }

    /** The ripe crops that give food, as they are or for a craft: what is sown and cut, and melons. */
    Set<String> fields() { return fields; }

    /** What there is to eat, what feeds at the least cost first. */
    List<String> foods(Inventory held, Options options) { return foods(new CostModel(pack, held, options)).toList(); }

    private Stream<String> foods(CostModel model) {
        var items = pack.items();
        return items.foods().stream().filter(model.fresh.cost()::containsKey)
            .sorted(Comparator.comparingDouble((String i) -> model.fresh.cost().get(i) / items.nutrition(i)).thenComparing(Comparator.naturalOrder()));
    }

    /**
     * The cheapest expansion. A price per item cannot tell whether the stock held of something is worth the station and
     * fuel it takes to turn into what is wanted, so each such draw the sources leave out is tried on the whole plan.
     */
    private static Expanded bestExpansion(CostModel model, Map<String, Integer> wants,
                                          Map<String, Set<String>> groups, Set<String> flex) {
        Map<String, List<CostModel.Making>> drawn = new LinkedHashMap<>();
        Expanded best = bestTools(model, wants, groups, flex, drawn);
        var tried = new HashSet<String>();
        while (true) {
            var expansion = best.expansion();
            String item = expansion.demanded.stream()
                .filter(i -> !tried.contains(i) && !expansion.undrawn(i).isEmpty()).findFirst().orElse(null);
            if (item == null) return best;
            tried.add(item);
            var trial = new LinkedHashMap<>(drawn);
            trial.put(item, expansion.undrawn(item));
            var candidate = bestTools(model, wants, groups, flex, trial);
            if (better(candidate, best)) {
                best = candidate;
                drawn = trial;
            }
        }
    }

    /** Whether the candidate gets more of what is wanted, or as much for less. */
    private static boolean better(Expanded candidate, Expanded best) {
        int missing = candidate.expansion().missing.size();
        int previous = best.expansion().missing.size();
        return missing < previous || missing == previous && candidate.expansion().cost < best.expansion().cost - 1e-6;
    }

    private static Expanded bestTools(CostModel model, Map<String, Integer> wants, Map<String, Set<String>> groups,
                                      Set<String> flex, Map<String, List<CostModel.Making>> drawn) {
        Map<String, Integer> ceilings = new LinkedHashMap<>();
        Expanded best = expand(model, wants, groups, flex, ceilings, drawn);
        var mined = new LinkedHashMap<String, Integer>();
        for (var step : best.steps()) {
            if (step instanceof GatherStep.Gather mining && mining.toolKind() != null && !mining.toolKind().equals("shears")) {
                mined.merge(mining.toolKind(), mining.count(), Integer::sum);
            } else if (step instanceof GatherStep.Transform transform) {
                mined.merge(transform.toolKind(), transform.count(), Integer::sum);
            }
        }
        for (var entry : mined.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).toList()) {
            String kind = entry.getKey();
            for (int rank = 1; rank <= 3; rank++) {
                if (model.ceiling(kind, rank) == null) continue;
                var trial = new LinkedHashMap<>(ceilings);
                trial.put(kind, rank);
                var candidate = expand(model, wants, groups, flex, trial, drawn);
                if (better(candidate, best)) {
                    best = candidate;
                    ceilings = trial;
                }
            }
        }
        return best;
    }

    private static Expanded expand(CostModel model, Map<String, Integer> wants, Map<String, Set<String>> groups,
                                   Set<String> flex, Map<String, Integer> ceilings,
                                   Map<String, List<CostModel.Making>> drawn) {
        var expansion = PlanExpansion.settle(model, wants, groups, flex, ceilings, drawn,
            (make, work) -> Replacements.decide(model, make, wants.keySet(), work));
        return new Expanded(expansion, expansion.ordered());
    }
}
