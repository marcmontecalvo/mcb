package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.Leap;
import java.util.Objects;

/** One leap for LeapMotor: over a gap, up onto a ledge by a wind charge, or down onto poured water. */
public record LeapOrder(String id, Leap kind, Spot source, Spot target, MovePolicy policy) {
    public LeapOrder {
        Objects.requireNonNull(kind, "kind");
        int dx = Math.abs(target.x() - source.x()), dz = Math.abs(target.z() - source.z());
        if ((dx == 0) == (dz == 0)) throw new IllegalArgumentException("a leap goes straight along one axis");
    }
}
