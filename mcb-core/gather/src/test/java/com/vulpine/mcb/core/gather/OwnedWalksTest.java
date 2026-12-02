package com.vulpine.mcb.core.gather;

import static com.vulpine.mcb.core.gather.Wilds.GROUND;
import static com.vulpine.mcb.core.gather.Wilds.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The walks of a gather job do not cut through what another running job owns, as a goto and a follower do not. */
class OwnedWalksTest {
    private static final String LOG = "minecraft:oak_log";
    /** The short way to the tree: two cells of dirt in a bedrock wall that is long to walk round. */
    private static final Set<Cell> PLUG = Set.of(c(7, GROUND, 0), c(7, GROUND + 1, 0));

    private Wilds wilds() {
        var wilds = new Wilds().tree(14, 0, 5).fill(7, -59, -40, 7, GROUND + 9, 40, "minecraft:bedrock");
        PLUG.forEach(cell -> wilds.world.set(cell, "minecraft:dirt"));
        wilds.body("a", 0, 0);
        return wilds;
    }

    /** The cells of the plug that are not dirt any more, whoever took them. */
    private static Set<Cell> cut(Wilds wilds) {
        var cut = new HashSet<Cell>();
        for (Cell cell : PLUG) if (!"minecraft:dirt".equals(wilds.world.state(cell))) cut.add(cell);
        return cut;
    }

    @Test
    void aGatherDigsThroughWhatNobodyOwns() {
        var wilds = wilds();
        wilds.gather(LOG, 3).run(3000).done();
        assertEquals(PLUG, cut(wilds), "through the plug is the shortest way: " + wilds.report());
    }

    @Test
    void aGatherGoesRoundTheCellsAnotherJobOwns() {
        var wilds = wilds();
        wilds.sim.hub().start(new OwningJob(PLUG), List.of());
        wilds.gather(LOG, 3).run(3000).done();
        assertTrue(wilds.held(LOG) >= 3, wilds::report);
        assertEquals(Set.of(), cut(wilds), "the plug is another job's: " + wilds.report());
    }
}
