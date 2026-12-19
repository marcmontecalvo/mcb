package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A player who stands between another's eye and the block that one breaks takes the blow: nothing breaks through them. */
class InTheWayTest {
    private static final Cell BLOCK = new Cell(0, 65, 0);
    private static final Pose EYE_AT = new Pose(0.5, 64, 4.5, 0, 0, true);

    private static boolean crosses(double x, double y, double z) {
        return InTheWay.crosses(ReachCheck.eye(EYE_AT), BLOCK, new Pose(x, y, z, 0, 0, true));
    }

    @Test
    void oneBetweenTheEyeAndTheBlockIsInTheWay() {
        assertTrue(crosses(0.5, 64, 2.5));
    }

    @Test
    void oneInTheSameCellIsInTheWay() {
        assertTrue(crosses(0.6, 64, 4.4));
    }

    @Test
    void oneBehindIsNot() {
        assertFalse(crosses(0.5, 64, 6.5));
    }

    @Test
    void oneBesideTheLineIsNot() {
        assertFalse(crosses(2.5, 64, 2.5));
    }

    @Test
    void oneBeyondTheBlockIsNot() {
        assertFalse(crosses(0.5, 64, -2.5));
    }

    @Test
    void oneBelowTheLineIsNot() {
        assertFalse(crosses(0.5, 61, 2.5));
    }
}
