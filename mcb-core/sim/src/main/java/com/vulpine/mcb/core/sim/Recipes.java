package com.vulpine.mcb.core.sim;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The few vanilla crafting recipes the simulator knows (enough for scaffolding, storage and
 * light), keyed by output item. A recipe lists what it needs; an ingredient that several items
 * can fill ("any planks") takes the option carried most, ties to the first option, so the same
 * inventory always crafts the same way.
 */
final class Recipes {
    private Recipes() {}

    /** {@code options} are interchangeable items; one kind is used for the whole {@code count}. */
    record Need(List<String> options, int count) {}

    /** {@code table}: needs a crafting table, otherwise the 2x2 inventory grid is enough. */
    record Recipe(String output, int count, boolean table, List<Need> needs) {
        /**
         * What crafting {@code times} times takes out of {@code have} (item -> count), or null when
         * the inventory is short of something.
         */
        Map<String, Integer> consume(Map<String, Integer> have, int times) {
            Map<String, Integer> take = new TreeMap<>();
            for (Need need : needs) {
                String best = null;
                int bestHave = -1;
                for (String option : need.options()) {
                    int n = have.getOrDefault(option, 0);
                    if (n > bestHave) {
                        best = option;
                        bestHave = n;
                    }
                }
                int total = need.count() * times;
                if (bestHave < total) return null;
                take.merge(best, total, Integer::sum);
            }
            return take;
        }
    }

    private static final List<String> WOODS = List.of(
        "oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak");
    private static final List<String> FUNGI = List.of("crimson", "warped");
    /** Stone-like materials: the block, and the prefix of its slab and stairs. */
    private static final Map<String, String> STONES = Map.of(
        "stone", "stone", "cobblestone", "cobblestone", "stone_bricks", "stone_brick", "sandstone", "sandstone",
        "andesite", "andesite", "diorite", "diorite", "granite", "granite", "bricks", "brick",
        "mossy_cobblestone", "mossy_cobblestone", "cobbled_deepslate", "cobbled_deepslate");

    private static final Map<String, Recipe> RECIPES = build();

    /** The recipe for an output item (bare or namespaced id), or null. */
    static Recipe find(String output) {
        return RECIPES.get(output.indexOf(':') < 0 ? "minecraft:" + output : output);
    }

    private static Map<String, Recipe> build() {
        Map<String, Recipe> m = new TreeMap<>();
        List<String> planks = new ArrayList<>();
        List<String> logs = new ArrayList<>();
        for (String wood : WOODS) {
            String planksId = ns(wood + "_planks");
            planks.add(planksId);
            List<String> trunks = List.of(wood + "_log", wood + "_wood", "stripped_" + wood + "_log", "stripped_" + wood + "_wood");
            logs.addAll(ids(trunks));
            put(m, planksId, 4, false, one(ids(trunks), 1));
            put(m, ns(wood + "_slab"), 6, true, one(List.of(planksId), 3));
            put(m, ns(wood + "_stairs"), 4, true, one(List.of(planksId), 6));
        }
        for (String fungus : FUNGI) {
            String planksId = ns(fungus + "_planks");
            planks.add(planksId);
            List<String> trunks = List.of(fungus + "_stem", fungus + "_hyphae", "stripped_" + fungus + "_stem", "stripped_" + fungus + "_hyphae");
            logs.addAll(ids(trunks));
            put(m, planksId, 4, false, one(ids(trunks), 1));
            put(m, ns(fungus + "_slab"), 6, true, one(List.of(planksId), 3));
            put(m, ns(fungus + "_stairs"), 4, true, one(List.of(planksId), 6));
        }
        planks.add(ns("bamboo_planks"));
        put(m, ns("bamboo_planks"), 2, false, one(ids(List.of("bamboo_block", "stripped_bamboo_block")), 1));
        Collections.sort(planks);
        Collections.sort(logs);
        stones(m);
        // Not sorted: on a tie coal wins over charcoal, the other way round from id order.
        List<String> coal = List.of(ns("coal"), ns("charcoal"));
        put(m, ns("stick"), 4, false, one(planks, 2));
        put(m, ns("crafting_table"), 1, false, one(planks, 4));
        put(m, ns("chest"), 1, true, one(planks, 8));
        put(m, ns("ladder"), 3, true, one(ids(List.of("stick")), 7));
        put(m, ns("torch"), 4, false, one(coal, 1), one(ids(List.of("stick")), 1));
        put(m, ns("lantern"), 1, true, one(ids(List.of("iron_nugget")), 8), one(ids(List.of("torch")), 1));
        put(m, ns("campfire"), 1, true, one(ids(List.of("stick")), 3), one(coal, 1), one(logs, 3));
        put(m, ns("furnace"), 1, true, one(ids(List.of("cobblestone")), 8));
        put(m, ns("iron_nugget"), 9, false, one(ids(List.of("iron_ingot")), 1));
        put(m, ns("scaffolding"), 6, true, one(ids(List.of("bamboo")), 6), one(ids(List.of("string")), 1));
        return Collections.unmodifiableMap(m);
    }

    private static void stones(Map<String, Recipe> m) {
        for (var e : STONES.entrySet()) {
            put(m, ns(e.getValue() + "_slab"), 6, true, one(List.of(ns(e.getKey())), 3));
            put(m, ns(e.getValue() + "_stairs"), 4, true, one(List.of(ns(e.getKey())), 6));
        }
    }

    private static void put(Map<String, Recipe> m, String output, int count, boolean table, Need... needs) {
        m.put(output, new Recipe(output, count, table, List.of(needs)));
    }

    private static Need one(List<String> options, int count) {
        return new Need(List.copyOf(options), count);
    }

    private static List<String> ids(List<String> bare) {
        return bare.stream().map(Recipes::ns).sorted().toList();
    }

    private static String ns(String bare) {
        return "minecraft:" + bare;
    }
}
