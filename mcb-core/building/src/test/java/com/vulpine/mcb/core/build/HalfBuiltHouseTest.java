package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A job started over a house somebody half built does the rest, and nothing but the rest. */
class HalfBuiltHouseTest {
    @Test
    void onlyTheMissingCellsAreBuiltFromJustTheMissingItems() {
        Map<Cell, String> wall = new LinkedHashMap<>();
        for (int x = 0; x < 6; x++) wall.put(new Cell(x, 65, 0), ScaffoldingTest.STONE);
        SimWorld w = ScaffoldingTest.ground();
        for (int x = 0; x < 3; x++) w.set(new Cell(x, 65, 0), ScaffoldingTest.STONE);
        SimBuild b = ScaffoldingTest.build(w, wall, Map.of(ScaffoldingTest.STONE, 3), BuildOptions.defaults());
        b.run(2000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : wall.keySet()) assertEquals(ScaffoldingTest.STONE, w.state(c), c.text());
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> bodies = (Map<String, Map<String, Object>>) b.job.snapshot().get("bodies");
        assertEquals(3, bodies.get("b0").get("placed"), String.valueOf(bodies));
    }
}
