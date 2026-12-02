package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.build.testing.SimBuild;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The tool a building body fells with. The feller asks the body for "the best it carries" (a null tool), which the
 * body resolves itself: an axe when it holds one, bare hands when it does not.
 */
class FellerToolTest {
    private static final String AXE = "minecraft:iron_axe";
    private static final int AXE_USES = 250;

    private record Felled(SimBuild build, SimBody body) {}

    private static Felled fell(SimWorld w, Map<String, Integer> kit, Cell feet) {
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        SimBody body = b.add("b0", feet, kit);
        b.start();
        b.run(3000);
        return new Felled(b, body);
    }

    private static SimWorld oneTree() {
        SimWorld w = SiteJobTest.ground();
        SiteJobTest.tree(w, -1, -1);
        return w;
    }

    private static void assertFelled(SimWorld w, Felled f) {
        assertEquals(JobStatus.DONE, f.build().job.status(), String.valueOf(f.build().job.snapshot()));
        for (int y = 65; y <= 68; y++) assertEquals("minecraft:air", w.state(new Cell(-1, y, -1)), "log at y=" + y);
    }

    @Test
    void aBodyHoldingAnAxeFellsWithTheAxe() {
        SimWorld w = oneTree();
        Felled f = fell(w, Map.of(AXE, 1, "minecraft:dirt", 8), new Cell(-3, 65, -3));
        assertFelled(w, f);
        int left = f.body().inventory().usesLeft(AXE);
        assertTrue(left < AXE_USES, "the axe took the logs: " + left + " of " + AXE_USES + " uses left");
    }

    @Test
    void aBodyWithoutAnAxeFellsByHand() {
        SimWorld w = oneTree();
        Felled f = fell(w, Map.of("minecraft:dirt", 8), new Cell(-3, 65, -3));
        assertFelled(w, f);
        assertEquals(0, f.body().inventory().count(AXE));
    }
}
