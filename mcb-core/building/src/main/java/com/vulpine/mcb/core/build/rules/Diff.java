package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Template against the live world: which cells to break, place, use and which are unknown, each list in
 * template order (build_plan.diff). Not ported: the Python ignore-properties argument (only the default
 * table is ever used).
 */
public record Diff(List<Cell> breaks, List<Place> places, List<Cell> unknown, List<UseAt> uses) {
    /** A cell to place and the target state to put there. */
    public record Place(Cell cell, String state) {}

    /** A cell to Use; {@code item} is the thing to hold ("#hoe", a plant id) or null for an empty hand. */
    public record UseAt(Cell cell, String item) {}

    /** Counts for reporting; {@code correct} counts non-air template cells only. */
    public record Progress(int correct, int wrong, int missing, int unknown) {}

    /** Classifies every template cell against the live world. */
    public static Diff compute(Template template, WorldView world, boolean keepExisting) {
        List<Cell> breaks = new ArrayList<>();
        List<Place> places = new ArrayList<>();
        List<Cell> unknown = new ArrayList<>();
        List<UseAt> uses = new ArrayList<>();
        for (Map.Entry<Cell, String> e : template.cells().entrySet()) {
            Cell pos = e.getKey();
            String target = e.getValue(), current = world.state(pos);
            switch (States.classify(target, current, keepExisting)) {
                case BREAK -> breaks.add(pos);
                case PLACE -> places.add(new Place(pos, target));
                case UNKNOWN -> unknown.add(pos);
                case USE -> uses.add(new UseAt(pos, States.useItem(target, current).item()));
                case OK, POUR, TEND -> { }
            }
        }
        return new Diff(breaks, places, unknown, uses);
    }

    /** Counts for reporting: a cell to Use is wrong, a cell to place is missing. */
    public static Progress progress(Template template, WorldView world, boolean keepExisting) {
        int correct = 0, wrong = 0, missing = 0, unknown = 0;
        for (Map.Entry<Cell, String> e : template.cells().entrySet()) {
            switch (States.classify(e.getValue(), world.state(e.getKey()), keepExisting)) {
                case OK -> {
                    if (!States.AIR.contains(States.parse(e.getValue()).name())) correct++;
                }
                case BREAK, USE -> wrong++;
                case PLACE, POUR, TEND -> missing++;
                case UNKNOWN -> unknown++;
            }
        }
        return new Progress(correct, wrong, missing, unknown);
    }
}
