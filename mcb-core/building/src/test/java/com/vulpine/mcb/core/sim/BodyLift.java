package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.world.Cell;

/**
 * Test-only door into the simulator's body for {@code build.testing.FaceBody}: the simulator's path
 * finder cannot climb a scaffolding column, so the test body moves its feet itself, one block per
 * climb time. Lives in the simulator's package because {@link SimBody#setFeet} is package-private;
 * goes away when the simulator climbs scaffolding (a request in the build report).
 */
public final class BodyLift {
    private BodyLift() {}

    public static void moveTo(SimBody body, Cell feet) {
        body.setFeet(feet);
    }
}
