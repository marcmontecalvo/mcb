package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Three bodies fill the live house site's pond (run 20261218T072522348765Z). The pool a body chose a stand from must
 * still be the pool when it arrives: a placement may take the cell it filled, and open cells, but never turn cells
 * that were ready into cells the pool no longer offers. Before the fill order was made monotone the inside of the
 * pond left the pool whenever a rim column opened and came back when it closed, and walks for it were cancelled as
 * pointless over and over (21 cancelled walks in this run, 2120 ticks).
 *
 * <p>The cause is asserted, not the cancel count: a cell that leaves the pool must have been filled. The few
 * cancels that remain are single-cell break walks that another body took from where it stood.
 */
class SiteWalkChurnTest {
    private static final String STAGE = "/stages/house-large-live_site_pond.json.gz";

    private static boolean filled(String state) {
        if (state == null || BlockState.isAir(state)) return false;
        String n = BlockState.name(state);
        return !n.equals("minecraft:water") && !n.equals("minecraft:lava");
    }

    @Test
    void aCellThePoolOffersLeavesItOnlyBecauseItWasFilled() {
        List<String> lost = new ArrayList<>();
        List<Set<Cell>> last = new ArrayList<>(List.of(Set.of()));
        long[] tick = {0};
        StageBench.Run r = StageBench.run(STAGE, 3, BuildOptions.UNTIL_SITE, 40_000, Map.of(), j -> {
            tick[0]++;
            Set<Cell> now = j.crew().siteFills();
            for (Cell c : last.get(0)) {
                if (!now.contains(c) && !filled(j.board().world().state(c))) lost.add("t=" + tick[0] + " " + c);
            }
            last.set(0, new HashSet<>(now));
            return false;
        }, true);
        System.out.println("CHURN ticks=" + r.result().ticks() + " failures=" + r.result().failures() + " lost=" + lost.size());
        assertEquals(List.of(), lost, "cells that left the pool while still to be filled");
        assertTrue(r.result().finished(), "the site is finished");
    }
}
