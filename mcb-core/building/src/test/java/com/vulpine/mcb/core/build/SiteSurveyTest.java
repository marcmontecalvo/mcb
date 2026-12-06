package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A body sees only the chunks round it. A player sent to build somewhere they cannot see walks over until the site
 * loads, then builds; only a site that stays unseen with the body standing by it ends the job site_unknown (issue 38).
 */
class SiteSurveyTest {
    private static final String PLANKS = "minecraft:oak_planks";
    /** Chunks a body sees round its own: small, so the site starts well out of sight. */
    private static final int SIGHT = 2;

    private final SimWorld world = new SimWorld();

    SiteSurveyTest() {
        world.fill(Box.of(new Cell(-140, 64, -14), new Cell(30, 64, 18)), "minecraft:stone");
    }

    private static Map<Cell, String> wall() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 6; x++) for (int y = 65; y <= 66; y++) cells.put(new Cell(x, y, 0), PLANKS);
        return cells;
    }

    private SimBuild build(Cell feet) {
        SimBuild b = SimBuild.sighted(world, SIGHT, BuildRig.template(wall()), BuildOptions.defaults(), List.of());
        b.add("a", feet, Map.of(PLANKS, 12));
        b.start();
        return b;
    }

    @Test
    void aBodyThatCannotSeeTheSiteWalksOverAndBuildsIt() {
        SimBuild b = build(new Cell(-120, 65, 4));
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : wall().keySet()) assertEquals(PLANKS, world.state(c));
    }

    @Test
    void aBodyThatSeesTheSiteMakesNoSurveyWalk() {
        SimBuild b = build(new Cell(-6, 65, 4));
        SimBody a = b.sim.bodies().iterator().next();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(a.pose().cell().x() > -20, "it stayed by the site: " + a.pose().cell());
    }

    @Test
    void theSightOfABodyEndsAtItsChunks() {
        SimBuild b = build(new Cell(-120, 65, 4));
        assertEquals("minecraft:stone", b.rig.world.state(new Cell(-120, 64, 4)));
        assertEquals(null, b.rig.world.state(new Cell(0, 64, 0)));
    }
}
