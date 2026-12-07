package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * House-large's site as the live run 20261206T234246389807Z left it (Java driver, --supply, seed 31415926, start
 * -24 64 56): every cut done but one, 322 fills left, the west half of the site a step below the ground with a pond
 * in it that runs on past the site's z=72 edge. The last cut was a seagrass on the pond's floor at -21 61 72, and the
 * only stand that reached it was in the pond (-18 62 70), a fill cell below the ground the job kept everybody out of:
 * the run ended site_blocked, the body waiting no_stand_or_items with 58 dirt in hand. The stage is the run's final
 * checkpoint widened with the terrain round it from the run's map (x -48..23, z 32..95), so the off-site pond and the
 * mounds the fills dig are as the body saw them; the body holds what it held.
 */
class LiveSitePondTest {
    private static final String STAGE = "/stages/house-large-live_site_pond.json.gz";
    private static final Cell SEAGRASS = new Cell(-21, 61, 72);

    @Test
    void theBodyWadesInForTheLastSeagrassAndFinishesTheSite() {
        StageBench.Run r = StageBench.run(STAGE, 1, BuildOptions.UNTIL_SITE, 40_000, Map.of(), j -> false, true);
        assertEquals("until_site", r.job().snapshot().get("stop"), r.job().snapshot().toString());
        String now = ((SimWorld) r.job().board().world()).state(SEAGRASS);
        assertTrue(!now.contains("seagrass") && !now.contains("water"), "the pond's floor is filled: " + now);
    }
}
