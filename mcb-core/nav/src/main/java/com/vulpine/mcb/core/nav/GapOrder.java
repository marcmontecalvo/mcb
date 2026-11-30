package com.vulpine.mcb.core.nav;

/** A level straight jump over 1..2 open cells (GapMotor): source and target 2..3 apart on one axis. */
public record GapOrder(String id, Spot source, Spot target, MovePolicy policy) {
    public GapOrder {
        int dx = Math.abs(target.x() - source.x()), dz = Math.abs(target.z() - source.z());
        if (source.y() != target.y() || (dx != 0 && dz != 0) || dx + dz < 2 || dx + dz > 3)
            throw new IllegalArgumentException("gap must be level and straight over 2..3 blocks");
    }
}
