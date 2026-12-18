package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.FussyReach;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A sound stand does the task from off its centre too, where a body really ends its walk. */
class WorkReachTest {
    private static final Cell FEET = new Cell(0, 65, 0);

    private static BuildTask task(BuildTask.Kind kind) {
        return new BuildTask(kind, new Cell(1, 66, 0), "minecraft:stone", "minecraft:stone", Map.of(), null, false, 0, false, false,
            false, false);
    }

    private static WorkReach reach(double loose) {
        return new FussyReach(null, Map.of(FEET, loose));
    }

    @Test
    void aPlaceIsSoundOnlyWhenEveryOffCentreEyeStillDoesIt() {
        assertTrue(reach(1).sound(FEET, task(BuildTask.Kind.PLACE)));
        assertTrue(reach(1).sound(FEET, task(BuildTask.Kind.SCAFFOLD)));
        assertFalse(reach(0.1).sound(FEET, task(BuildTask.Kind.PLACE)));
    }

    @Test
    void onlyAPlaceAsksForMoreThanTheCentre() {
        assertTrue(reach(0.1).sound(FEET, task(BuildTask.Kind.BREAK)));
        assertTrue(reach(0.1).sound(FEET, task(BuildTask.Kind.USE)));
    }

    @Test
    void aStandThatDoesNotDoTheTaskIsNotSound() {
        assertFalse(reach(1).sound(FEET.offset(3, 0, 0), task(BuildTask.Kind.BREAK)));
    }
}
