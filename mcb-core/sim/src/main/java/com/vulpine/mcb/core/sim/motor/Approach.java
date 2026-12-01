package com.vulpine.mcb.core.sim.motor;

/** Walking out to a block's edge: gives up when the body stops getting closer. */
final class Approach {
    private static final int STALL = 60;

    private double best;
    private int since = -1;

    /** True when nothing was gained for three seconds. */
    boolean stalled(double progress, int tick) {
        if (progress > best + .02) {
            best = progress;
            since = tick;
        } else if (since < 0) {
            since = tick;
        }
        return tick - since > STALL;
    }

    void reset() {
        best = 0;
        since = -1;
    }
}
