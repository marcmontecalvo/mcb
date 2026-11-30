package com.vulpine.mcb.core.item;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Recipes by id, by what they make and by what they smelt; in the order given. */
public final class RecipeTable {
    private final Map<String, Recipe> byId = new LinkedHashMap<>();
    private final Map<String, List<Recipe>> byOutput = new LinkedHashMap<>();
    private final Map<Recipe.Station, Map<String, Recipe>> bySmelted = new EnumMap<>(Recipe.Station.class);

    private RecipeTable() {}

    public static RecipeTable of(Collection<Recipe> recipes) {
        RecipeTable t = new RecipeTable();
        for (Recipe r : recipes) {
            if (t.byId.put(r.id(), r) != null) throw new IllegalArgumentException("two recipes named " + r.id());
            t.byOutput.computeIfAbsent(r.output(), k -> new ArrayList<>()).add(r);
            if (r.cookTicks() > 0) {
                var smelted = t.bySmelted.computeIfAbsent(r.station(), k -> new HashMap<>());
                for (String item : r.inputItems()) smelted.putIfAbsent(item, r);
            }
        }
        return t;
    }

    /** The vanilla game's recipes. */
    public static RecipeTable vanilla() {
        return GamePack.vanilla().recipes();
    }

    public Collection<Recipe> all() {
        return Collections.unmodifiableCollection(byId.values());
    }

    /** The recipe of this id, or null. */
    public Recipe get(String id) {
        return byId.get(id);
    }

    /** Every recipe that makes {@code item}. */
    public List<Recipe> producing(String item) {
        return Collections.unmodifiableList(byOutput.getOrDefault(item, List.of()));
    }

    /** What a furnace makes of {@code item}, or null when it does not smelt. */
    public Recipe smelting(String item) {
        return smelting(Recipe.Station.FURNACE, item);
    }

    /** What {@code station} (a furnace, smoker, blast furnace or campfire) makes of {@code item}, or null. */
    public Recipe smelting(Recipe.Station station, String item) {
        return bySmelted.getOrDefault(station, Map.of()).get(item);
    }
}
