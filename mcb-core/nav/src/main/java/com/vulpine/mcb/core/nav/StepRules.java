package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;

/**
 * The terrain policy StepMotor checks one step against (its JSON {@code terrain_policy}).
 * materials: blocks it may place, preferred first; protectedCells / protectedBlocks are never
 * broken or placed into; reserveBlocks stay in the inventory; tickLimit bounds the step.
 */
public record StepRules(boolean allowBreak, boolean allowPlace, boolean allowBridge, boolean allowPillar,
                        int breakBudget, int placeBudget, int reserveBlocks, int maxSupportStack, int tickLimit,
                        List<String> materials, Set<String> protectedBlocks, Set<Cell> protectedCells) {
    public StepRules {
        materials = List.copyOf(materials);
        protectedBlocks = Set.copyOf(protectedBlocks);
        protectedCells = Set.copyOf(protectedCells);
    }
}
