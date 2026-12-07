package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.vulpine.mcb.core.body.Action;
import org.junit.jupiter.api.Test;

/**
 * A body standing on a lily pad (feet 3/32 over the pad's cell, the pond under it) is not shut in: a player steps
 * off the pad, ashore or into the water. House-large run 20261207T002756705445Z left the body on a pad at
 * (-47, 63.09375, 110) after exploring; every walk from there ended unreachable boxed_in at its start, and the details
 * phase stood still for half an hour.
 */
class LilyPadStartTest {
    /** Land to the east (x 3..10, feet y 63), a pond to the west (x -4..2) of the given depth, a pad at (0, 63, 0). */
    private static NavRig pond(int depth) {
        NavRig rig = NavRig.walking().floor(3, 10, -4, 4, 63).floor(-4, 2, -4, 4, 63 - depth);
        for (int x = -4; x <= 2; x++)
            for (int z = -4; z <= 4; z++)
                for (int y = 63 - depth; y <= 62; y++) rig.block(x, y, z, "minecraft:water");
        rig.block(0, 63, 0, "minecraft:lily_pad");
        rig.body.at(0.5, 63.09375, 0.5).onGround(true);
        return rig;
    }

    private static void assertWalksAshore(int depth) {
        NavRig rig = pond(depth);
        GoToAction walk = rig.goTo(NavRig.standOn(6, 63, 0));
        rig.run(walk, 1200);
        assertFalse(walk.boxedIn(), depth + " deep: " + walk.detail());
        assertEquals(Action.Status.DONE, walk.status(), depth + " deep: " + walk.detail());
    }

    @Test
    void fromAPadOnADeepPondTheBodyGetsAshore() {
        assertWalksAshore(3);
    }

    @Test
    void fromAPadOnAShallowPondTheBodyGetsAshore() {
        assertWalksAshore(1);
    }
}
