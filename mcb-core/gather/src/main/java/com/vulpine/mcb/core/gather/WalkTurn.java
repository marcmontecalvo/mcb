package com.vulpine.mcb.core.gather;

/**
 * One walk to many blocks a tick, shared by a job's bodies: looking for the places to stand is done inside the
 * tick the walk starts in ({@link MineTargets#CANDIDATES} says what it costs), so two bodies never pay for it at once.
 */
final class WalkTurn {
    private long taken = Long.MIN_VALUE;

    boolean take(long tick) {
        if (taken == tick) return false;
        taken = tick;
        return true;
    }
}
