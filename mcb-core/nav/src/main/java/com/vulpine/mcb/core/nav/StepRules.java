package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

/**
 * The terrain policy StepMotor checks one step against (its JSON {@code terrain_policy}).
 * materials: blocks it may place, preferred first; protectedCells / protectedBlocks are never
 * broken or placed into; reserve: how many of an item stay in the inventory, whatever else it carries; tickLimit bounds
 * the step.
 */
public record StepRules(boolean allowBreak, boolean allowPlace, boolean allowBridge, boolean allowPillar,
                        int breakBudget, int placeBudget, Map<String, Integer> reserve, int maxSupportStack, int tickLimit,
                        List<String> materials, Set<String> protectedBlocks, Set<Cell> protectedCells) {
    public StepRules {
        reserve = Map.copyOf(reserve);
        materials = List.copyOf(materials);
        protectedBlocks = Set.copyOf(protectedBlocks);
        protectedCells = Set.copyOf(protectedCells);
    }

    /** The first of the materials the body holds more of than it keeps back, null when there is none. */
    public static String spendable(Iterable<String> materials, Map<String, Integer> reserve, ToIntFunction<String> held) {
        for (String m : materials) if (held.applyAsInt(m) > reserve.getOrDefault(m, 0)) return m;
        return null;
    }

    /**
     * Whether the click that puts a step's block down sneaks: scaffolding on scaffolding goes sideways without, and a furnace, a hopper or a chest under the feet
     * opens, and nothing is placed. A bot in a hole three deep between hoppers tried its way up twice and sat there for good (live base, January 1). On a
     * scaffolding floor sneaking drops the body through.
     */
    public static boolean sneaks(boolean ontoScaffold, boolean answers, boolean inScaffold) {
        return ontoScaffold || answers && !inScaffold;
    }
}
