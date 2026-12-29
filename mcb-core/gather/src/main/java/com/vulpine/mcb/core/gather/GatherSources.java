package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Loot;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.SourceFacts.DepositKind;
import com.vulpine.mcb.core.item.Transform;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

final class GatherSources {
    record Block(String block, int rank, double yield, double hardness, String kind,
                 double search, DepositKind deposit, boolean required, boolean known, int margin) {}
    record Animal(String type, Loot loot, String toolKind, boolean known) {}

    static final Set<Recipe.Station> STATIONS = Set.of(
        Recipe.Station.INVENTORY, Recipe.Station.CRAFTING_TABLE, Recipe.Station.FURNACE);
    private static final Set<String> ANIMALS = Set.of("creature", "water_creature", "ambient");
    private static final Map<String, Double> SEARCH = Map.of(
        "tree", 120.0, "surface", 240.0, "field", 4000.0, "underground", 400.0, "mob", 200.0);
    private static final String FIELD = "field";

    final Map<String, List<Block>> blocks = new HashMap<>();
    final Map<String, List<Animal>> animals = new HashMap<>();
    final Map<String, List<Recipe>> recipes = new HashMap<>();
    final Map<String, List<Transform>> transforms = new HashMap<>();
    final Set<String> producible = new TreeSet<>();

    GatherSources(GamePack pack, Set<String> known) {
        var sourced = new TreeSet<>(pack.sources().keySet());
        sourced.addAll(known);
        for (String block : sourced) {
            var source = pack.sources().get(block);
            var facts = pack.blocks().of(block);
            if (source != null && source.requiresTool() != null && facts.item() != null) {
                add(blocks, facts.item(), new Block(block, 0, 1, facts.hardness(), source.requiresTool(),
                    search(pack, block, known), source.deposit(), true, known.contains(block), 0));
            }
        }
        for (String block : pack.drops().blocks()) {
            if (!sourced.contains(block) || !pack.blocks().has(block)) continue;
            var source = pack.sources().get(block);
            if (source != null && source.requiresTool() != null) continue;
            if (source != null && source.crop() != null) continue;
            var facts = pack.blocks().of(block);
            String kind = facts.mineable().stream().findFirst().orElse(null);
            var seen = new HashSet<String>();
            for (String tier : pack.drops().harvestTiers()) {
                for (var drop : pack.drops().of(block, tier)) {
                    if (drop.expected() <= 0 || !seen.add(drop.item())) continue;
                    add(blocks, drop.item(), new Block(block, pack.drops().rank(tier), drop.expected(),
                        facts.hardness(), kind, search(pack, block, known), deposit(pack, block), false, known.contains(block),
                        margin(drop)));
                }
            }
        }
        // The drop table has what a crop just sown drops; what is listed is what a ripe one gives.
        pack.sources().forEach((block, source) -> {
            for (var drop : source.gives()) {
                add(blocks, drop.item(), new Block(block, 0, drop.expected(), pack.blocks().of(block).hardness(), null,
                    search(pack, block, known), source.deposit(), false, known.contains(block), margin(drop)));
            }
        });
        pack.mobs().forEach((type, mob) -> {
            if (!sourced.contains(type) || !mob.passive() || !ANIMALS.contains(mob.category())) return;
            for (var loot : mob.drops()) addAnimal(type, loot, null, known);
            for (var interaction : mob.interactions()) {
                var tool = pack.items().tool(interaction.item());
                if (tool != null && ToolPolicy.KINDS.contains(tool.kind())) addAnimal(type, interaction.gives(), tool.kind(), known);
            }
        });
        for (var recipe : pack.recipes().all()) {
            if (STATIONS.contains(recipe.station())) add(recipes, recipe.output(), recipe);
        }
        for (var transform : pack.transforms()) {
            if (!transform.inPlace()) add(transforms, transform.output(), transform);
        }
    }

    private void addAnimal(String type, Loot loot, String kind, Set<String> known) {
        if (loot.expected() > 0) add(animals, loot.item(), new Animal(type, loot, kind, known.contains(type)));
    }

    private <T> void add(Map<String, List<T>> index, String key, T value) {
        producible.add(key);
        index.computeIfAbsent(key, ignored -> new ArrayList<>()).add(value);
    }

    /** What grows where somebody sowed it. */
    static boolean field(GamePack pack, String block) {
        var source = pack.sources().get(block);
        return source != null && FIELD.equals(source.where());
    }

    /** What the ground is made of where a body walks: dirt, grass, sand and the like, no flower and no reed. */
    static boolean ground(GamePack pack, String block) {
        var source = pack.sources().get(block);
        return source != null && "surface".equals(source.where()) && pack.blocks().of(block).fullCube();
    }

    /** A field is far to look for and is not searched for once it is seen; the others are priced by what is usual. */
    private static double search(GamePack pack, String block, Set<String> known) {
        var source = pack.sources().get(block);
        if (field(pack, block) && known.contains(block)) return 0;
        return source == null ? 300 : SEARCH.getOrDefault(source.where(), 300.0);
    }

    /** A block with no source of its own (only ever seen) is bulk. */
    private static DepositKind deposit(GamePack pack, String block) {
        var source = pack.sources().get(block);
        return source == null ? DepositKind.BULK : source.deposit();
    }

    static int margin(Loot drop) {
        if (drop.certain()) return 0;
        if (drop.chance() >= 0.5) return 1;
        return Math.min(10, Math.max(2, (int) Math.ceil(0.5 / drop.chance() - CostModel.EPS)));
    }
}
