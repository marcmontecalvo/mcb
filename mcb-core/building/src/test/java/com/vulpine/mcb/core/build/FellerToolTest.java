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
 * The tool a building body breaks and fells with: the lowest carried tier that harvests the block (saving
 * diamond/netherite durability), bare hands when no matching tool is carried and the hand harvests it.
 */
class FellerToolTest {
    private static final String AXE = "minecraft:iron_axe";
    private static final String WOODEN_AXE = "minecraft:wooden_axe";
    private static final String DIAMOND_AXE = "minecraft:diamond_axe";
    private static final int AXE_USES = 250;
    private static final int WOODEN_USES = 59;
    private static final int STONE_USES = 131;
    private static final int DIAMOND_USES = 1561;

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

    @Test
    void aBodyWithTwoAxesFellsWithTheLowerTierAndSparesTheDiamondOne() {
        SimWorld w = oneTree();
        Felled f = fell(w, Map.of(WOODEN_AXE, 1, DIAMOND_AXE, 1, "minecraft:dirt", 8), new Cell(-3, 65, -3));
        assertFelled(w, f);
        assertTrue(f.body().inventory().usesLeft(WOODEN_AXE) < WOODEN_USES, "wooden axe took the logs");
        assertTrue(f.body().inventory().uses(DIAMOND_AXE).isEmpty()
            || f.body().inventory().usesLeft(DIAMOND_AXE) == DIAMOND_USES,
            "diamond axe was spared: " + f.body().inventory().uses(DIAMOND_AXE));
    }

    @Test
    void buildSiteClearingConservesTools() {
        SimWorld w = SiteJobTest.ground();
        w.set(new Cell(0, 65, 0), "minecraft:dirt");
        w.set(new Cell(1, 65, 0), "minecraft:stone");
        w.set(new Cell(2, 65, 0), "minecraft:iron_ore");
        w.set(new Cell(0, 65, 1), "minecraft:short_grass");
        Map<String, Integer> kit = Map.of(
            "minecraft:wooden_shovel", 1,
            "minecraft:diamond_shovel", 1,
            "minecraft:wooden_pickaxe", 1,
            "minecraft:stone_pickaxe", 1,
            "minecraft:diamond_pickaxe", 1,
            "minecraft:dirt", 8);
        Felled f = fell(w, kit, new Cell(-3, 65, -3));
        assertEquals(JobStatus.DONE, f.build().job.status(), String.valueOf(f.build().job.snapshot()));
        var inv = f.body().inventory();
        assertEquals(WOODEN_USES - 1, inv.usesLeft("minecraft:wooden_shovel"), "wooden shovel took the dirt: " + inv.uses("minecraft:wooden_shovel"));
        assertEquals(DIAMOND_USES, inv.usesLeft("minecraft:diamond_shovel"), "diamond shovel spared: " + inv.uses("minecraft:diamond_shovel"));
        assertEquals(WOODEN_USES - 1, inv.usesLeft("minecraft:wooden_pickaxe"), "wooden pickaxe took the stone: " + inv.uses("minecraft:wooden_pickaxe"));
        assertEquals(STONE_USES - 1, inv.usesLeft("minecraft:stone_pickaxe"), "stone pickaxe took the iron_ore: " + inv.uses("minecraft:stone_pickaxe"));
        assertEquals(DIAMOND_USES, inv.usesLeft("minecraft:diamond_pickaxe"), "diamond pickaxe spared: " + inv.uses("minecraft:diamond_pickaxe"));
    }
}
