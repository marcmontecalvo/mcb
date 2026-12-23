package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import java.util.Objects;

/** One pending edit: break, place {@code state} into, use, or hang something in {@code cell} on the side {@code state} names. */
public record Work(Cell cell, Goal.Purpose purpose, String state) {
    public Work {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(purpose, "purpose");
        if (purpose == Goal.Purpose.PLACE || purpose == Goal.Purpose.HANG) Objects.requireNonNull(state, "a place needs the state, a hang the side");
        else if (state != null) throw new IllegalArgumentException("only a place or hang carries a state");
    }

    public static Work place(Cell c, String state) { return new Work(c, Goal.Purpose.PLACE, state); }

    public static Work breakAt(Cell c) { return new Work(c, Goal.Purpose.BREAK, null); }

    public static Work use(Cell c) { return new Work(c, Goal.Purpose.USE, null); }

    /** A sign's front or back, from that side of it. */
    public static Work useSide(Cell c, boolean front) { return new Work(c, front ? Goal.Purpose.USE_FRONT : Goal.Purpose.USE_BACK, null); }

    /** Something that is no block goes into {@code c}, looking to {@code side}: a frame, a painting, an armor stand ("up"). */
    public static Work hang(Cell c, String side) { return new Work(c, Goal.Purpose.HANG, side); }

    /** As a goal with nothing avoided. */
    public Goal.Reach goal() {
        return new Goal.Reach(cell, purpose, state, java.util.Set.of());
    }
}
