package com.vulpine.mcb.core.arena.plan;

/** A body that walks: footprint width, height, longest step up and longest drop. */
public record Walker(int width, int height, int up, int drop) {
    public static final Walker PLAYER = new Walker(1, 2, 1, PlanLimits.MAX_DROP);
    public static final Walker RAVAGER = new Walker(2, 4, 1, PlanLimits.MAX_DROP);
}
