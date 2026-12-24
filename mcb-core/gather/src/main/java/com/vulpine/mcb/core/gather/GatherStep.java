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

    /**
     * What the replacement of worn tools asks of a step that wears one.
     *
     * @param awaits the worn tool whose replacement the step comes after: it does not start while a plan says so; null
     *     for a step that waits for none
     * @param barred worn tools the step may not wear, because it is a part of making their replacements without them
     */
    record Hold(String awaits, List<String> barred) {
        static final Hold NONE = new Hold(null, List.of());

        public Hold {
            barred = List.copyOf(barred);
        }
    }

    default Hold hold() { return Hold.NONE; }

    /** The same step under this hold; a step that wears no tool has none. */
    default GatherStep with(Hold hold) { return this; }

    record Gather(String block, int count, String toolKind, String minTier, String item, int itemCount,
                  int margin, double expected, List<List<String>> alternatives, Hold hold) implements GatherStep {
        public Gather {
            alternatives = alternatives.stream().map(List::copyOf).toList();
        }
        Gather(String block, int count, String toolKind, String minTier, String item, int itemCount,
               int margin, double expected, List<List<String>> alternatives) {
            this(block, count, toolKind, minTier, item, itemCount, margin, expected, alternatives, Hold.NONE);
        }
        @Override public Gather with(Hold other) {
            return new Gather(block, count, toolKind, minTier, item, itemCount, margin, expected, alternatives, other);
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
            return outputs.stream().distinct().toList();
        }
    }

    record Hunt(String entityType, int count, String item, int itemCount, String weapon,
                double expected, int margin) implements GatherStep {}

    record Shear(String entityType, int count, String item, int itemCount,
                 double expected, int margin, Hold hold) implements GatherStep {
        Shear(String entityType, int count, String item, int itemCount, double expected, int margin) {
            this(entityType, count, item, itemCount, expected, margin, Hold.NONE);
        }
        @Override public Shear with(Hold other) {
            return new Shear(entityType, count, item, itemCount, expected, margin, other);
        }
    }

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
                     String toolKind, int resultCount, Hold hold) implements GatherStep {
        Transform(String transformId, int count, String input, String output, String toolKind, int resultCount) {
            this(transformId, count, input, output, toolKind, resultCount, Hold.NONE);
        }
        @Override public Transform with(Hold other) {
            return new Transform(transformId, count, input, output, toolKind, resultCount, other);
        }
    }

    record PlaceStation(String kind) implements GatherStep {}

    record Equip(String item) implements GatherStep {}
}
