package com.vulpine.mcb.core.nav;

/** One flight for GlideMotor: to the ground nearest the target, on no more than this many rockets. */
public record FlightOrder(String id, Spot target, int rockets) {
    public FlightOrder {
        if (rockets < 1) throw new IllegalArgumentException("a flight takes a rocket");
    }
}
