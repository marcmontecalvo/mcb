package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A body with nothing to do for a moment waits by the boxes on the ground, but not one that builds the fortieth floor. */
class WaitUpThereTest {
    @Test
    void nobodyGoesDownATowerToWait() {
        SimWorld w = new SimWorld();
        for (int x = -20; x <= 90; x++) for (int z = -20; z <= 20; z++) w.set(new Cell(x, 64, z), "minecraft:stone");
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 70; x++) for (int y : new int[] {65, 100}) cells.put(new Cell(x, y, 0), "minecraft:stone");
        Cell box = new Cell(-6, 65, 0);
        w.putContainer(box, "minecraft:barrel", Map.of("minecraft:stone", 64));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        b.add("a", new Cell(20, 65, 5), Map.of());
        b.start();
        Crew crew = b.job.crew();
        assertNotNull(crew.meetingStand("a", new Cell(20, 65, 5), 0));
        assertNull(crew.meetingStand("a", new Cell(20, 101, 0), 0));
    }
}
