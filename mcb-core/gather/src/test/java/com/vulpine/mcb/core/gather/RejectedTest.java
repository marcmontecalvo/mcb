package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.world.Cell;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Work a body turned down is left alone for a while, and only near where it was turned down. */
class RejectedTest {
    @Test
    void whatIsRejectedStaysSoForAWhileAndOnlyThere() {
        var rejected = new Rejected();
        Cell tree = new Cell(9, 64, 9), here = new Cell(0, 64, 0);
        rejected.add(tree, here, 10);
        assertEquals(Set.of(tree), rejected.at(new Cell(2, 64, 0), 100));
        assertEquals(Set.of(), rejected.at(here, 10 + Rejected.AGAIN_TICKS));
        rejected.add(tree, here, 1000);
        assertEquals(Set.of(), rejected.at(new Cell(6, 64, 0), 1001));
        assertEquals(Set.of(), rejected.at(here, 1002));
    }
}
