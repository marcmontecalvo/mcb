package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The count of cells still to fly must never be more than it takes, or a search misses the shortest way. */
class HandsTest {
    private static final Cell CELL = new Cell(0, 0, 0);

    private static Vec from(double x, double y, double z) {
        return new Vec(x + .5, y + .5, z + .5);
    }

    @Test
    void nothingIsLeftInReach() {
        assertEquals(0, Hands.left(from(3, 4, 0), CELL, 5));
    }

    @Test
    void alongOneAxisItIsTheRestOfTheDistance() {
        assertEquals(15, Hands.left(from(0, -20, 0), CELL, 5), 1e-9);
    }

    @Test
    void everyStepTakesAtMostOneOff() {
        Random random = new Random(7);
        for (int i = 0; i < 5000; i++) {
            int[] at = {random.nextInt(41) - 20, random.nextInt(41) - 20, random.nextInt(41) - 20};
            double here = Hands.left(from(at[0], at[1], at[2]), CELL, 5.4);
            for (int axis = 0; axis < 3; axis++)
                for (int step = -1; step <= 1; step += 2) {
                    int[] next = at.clone();
                    next[axis] += step;
                    double there = Hands.left(from(next[0], next[1], next[2]), CELL, 5.4);
                    assertTrue(there >= here - 1 - 1e-9, () -> at[0] + "," + at[1] + "," + at[2]);
                }
        }
    }
}
