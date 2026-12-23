package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** What a walk tells its caller once it is over. */
class GoToActionTest {
    @Test
    void aWalkSaysWhichBlocksItPutDownWhetherItArrivedOrNot() {
        Cell low = new Cell(1, 65, 0), high = new Cell(1, 66, 0);
        GoToAction walk = new GoToAction(Goal.standOn(new Cell(1, 67, 0)));
        assertEquals(List.of(), walk.placed(), "nothing before it ends");
        walk.settle(new NavOutcome("stuck", null, null, 40, 1, 0, "", "", false, List.of(low, high), Map.of(), 0, "",
            new TreeSet<>()));
        assertEquals(List.of(low, high), walk.placed());
    }

    @Test
    void aWalkUnderWaySaysWhatItHasBrokenSoFar() {
        Map<Cell, String> broken = new java.util.HashMap<>();
        GoToAction walk = new GoToAction(Goal.standOn(new Cell(1, 67, 0)), () -> broken);
        assertEquals(Map.of(), walk.broken());
        broken.put(new Cell(1, 64, 0), "minecraft:stone");
        assertEquals(Map.of(new Cell(1, 64, 0), "minecraft:stone"), walk.broken());
    }
}
