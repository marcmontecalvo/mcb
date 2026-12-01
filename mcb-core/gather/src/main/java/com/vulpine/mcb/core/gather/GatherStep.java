package com.vulpine.mcb.core.gather;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public sealed interface GatherStep {
    default String group() {
        return switch (this) {
            case Craft craft -> craft.station();
            case Smelt smelt -> smelt.station();
            default -> "gather";
        };
    }

    record Gather(String block, int count, String toolKind, String minTier, String item, int itemCount,
                  int margin, double expected, List<List<String>> alternatives) implements GatherStep {
        public Gather {
            alternatives = alternatives.stream().map(List::copyOf).toList();
        }
        public List<String> sources() {
            var sources = new ArrayList<String>();
            sources.add(block);
            alternatives.forEach(pair -> sources.add(pair.get(1)));
            return List.copyOf(sources);
        }
        public List<String> outputs() {
            var outputs = new ArrayList<String>();
            outputs.add(item);
            alternatives.forEach(pair -> outputs.add(pair.getFirst()));
            return List.copyOf(outputs);
        }
    }

    record Hunt(String entityType, int count, String item, int itemCount, String weapon,
                double expected, int margin) implements GatherStep {}

    record Shear(String entityType, int count, String item, int itemCount,
                 double expected, int margin) implements GatherStep {}

    record Craft(String recipeId, int times, String station, String result,
                 List<List<Object>> ingredients, int resultCount) implements GatherStep {
        public Craft {
            ingredients = ingredients.stream().map(List::copyOf).toList();
        }
        static Craft of(String recipe, int times, String station, String item,
                        Map<String, Integer> used, int output) {
            return new Craft(recipe, times, station, item,
                used.entrySet().stream().map(e -> List.<Object>of(e.getKey(), e.getValue())).toList(), output);
        }
    }

    record Smelt(String recipeId, int count, String fuel, int fuelCount, String station,
                 String result, String ingredient, int resultCount) implements GatherStep {}

    record Transform(String transformId, int count, String input, String output,
                     String toolKind, int resultCount) implements GatherStep {}

    record PlaceStation(String kind) implements GatherStep {}

    record Equip(String item) implements GatherStep {}
}
