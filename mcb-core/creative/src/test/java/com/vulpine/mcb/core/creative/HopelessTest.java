package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HopelessTest {
    private static final Cell BURIED = new Cell(3, 3, 3), CLOSES = new Cell(5, 3, 3);
    private final Hopeless hopeless = new Hopeless();

    HopelessTest() {
        hopeless.add(BURIED);
        hopeless.addShutting(CLOSES);
    }

    @Test
    void anOpeningNearGivesEveryCellAnotherChance() {
        hopeless.changed(new Cell(9, 3, 3));
        assertFalse(hopeless.contains(BURIED) || hopeless.contains(CLOSES));
    }

    @Test
    void aBlockPutDownOnlyHelpsWhatTouchesItAndWhatWaitedForTheWork() {
        hopeless.filled(new Cell(9, 3, 3));
        assertTrue(hopeless.contains(BURIED));
        assertFalse(hopeless.contains(CLOSES));
        hopeless.filled(new Cell(3, 4, 3));
        assertFalse(hopeless.contains(BURIED));
    }

    @Test
    void whatIsFarAwayChangesNothing() {
        hopeless.changed(new Cell(40, 3, 3));
        hopeless.filled(new Cell(40, 3, 3));
        assertEquals(Set.of(BURIED, CLOSES), Set.copyOf(hopeless.section(new Cell(0, 0, 0))));
    }
}
