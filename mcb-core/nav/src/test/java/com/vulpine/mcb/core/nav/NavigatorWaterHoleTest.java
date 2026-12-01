package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Wading into one-deep water through a block in the way. The feet cell of such a stance holds water, which
 * is walked into, not cut: an edit step whose cut list named it was refused, and the search had no other
 * way in (small-house run 20261201T020401367420Z: a drop pickup to a water hole under leaves, two plans of
 * 10000 of 10000 nodes for a goal three blocks away).
 */
class NavigatorWaterHoleTest {
    private static final String GRASS = "minecraft:grass_block[snowy=false]";
    private static final String DIRT = "minecraft:dirt";
    private static final String STONE = "minecraft:stone";
    private static final String WATER = "minecraft:water[level=0]";
    private static final String LEAVES = "minecraft:oak_leaves[distance=2,persistent=false,waterlogged=false]";

    /** The run's terrain at tick 270 around the hole (x -21..-17, z 59..63), on open grass. */
    private static NavRig pond() {
        NavRig rig = NavRig.walking();
        rig.world.fill(new Box(new Cell(-34, 58, 46), new Cell(-4, 61, 76)), DIRT);
        rig.world.fill(new Box(new Cell(-34, 62, 46), new Cell(-4, 62, 76)), GRASS);
        for (int[] w : new int[][] {{-21, 61}, {-19, 61}, {-21, 62}, {-20, 62}, {-21, 63}, {-20, 63}, {-19, 63}, {-18, 63}}) {
            rig.block(w[0], 62, w[1], WATER);
        }
        String[] canopy = {
            "..LLL", // z 59, x -21..-17; the same at y 64 and y 65
            "L..LL",
            "LLLLL",
            ".LLL.",
            ".....",
        };
        for (int y = 64; y <= 65; y++) {
            for (int dz = 0; dz < 5; dz++) {
                for (int dx = 0; dx < 5; dx++) {
                    if (canopy[dz].charAt(dx) == 'L') rig.block(-21 + dx, y, 59 + dz, LEAVES);
                }
            }
        }
        rig.body.at(-19.44, 63, 60.15).inventory(new Inventory(Map.of(DIRT, 131), 20));
        return rig;
    }

    /** Arrives wading on the bed, having cut the leaves over the water ({@code over}) and nothing but leaves. */
    private static void assertWadesIn(NavRig rig, GoToAction walk, Cell hole, Set<Cell> over) {
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(hole, Arrival.feet(rig.pose()), "the body wades on the bed of the hole");
        var broken = walk.outcome().broken();
        assertTrue(broken.keySet().containsAll(over), "the leaves over the water are cut: " + broken);
        assertTrue(broken.values().stream().allMatch(LEAVES::equals), "nothing but leaves is cut: " + broken);
        assertTrue(walk.outcome().placed().isEmpty(), walk.outcome().placed().toString());
        for (var plan : rig.named("plan_finished")) {
            assertTrue((int) plan.fields().get("expanded") < 1000, "no flood for a goal next to the body: " + plan.fields());
        }
    }

    @Test
    void aWaterHoleUnderLeavesOneDownIsEnteredByCuttingTheLeavesOverIt() {
        NavRig rig = pond();
        Cell hole = new Cell(-19, 62, 61);
        assertWadesIn(rig, rig.goTo(NavRig.standOn(hole.x(), hole.y(), hole.z())), hole,
            Set.of(new Cell(-19, 64, 61), new Cell(-19, 65, 61)));
    }

    @Test
    void aWaterCellAtFeetLevelUnderALeafIsEnteredByCuttingTheLeaf() {
        // A one-wide stone corridor; its far cell holds still water on the floor with a leaf at head height.
        NavRig rig = NavRig.walking().floor(-1, 4, -1, 1, 64);
        for (int x = -1; x <= 4; x++) {
            for (int y = 64; y <= 66; y++) rig.block(x, y, -1, STONE).block(x, y, 1, STONE);
        }
        for (int y = 64; y <= 66; y++) rig.block(-1, y, 0, STONE).block(4, y, 0, STONE);
        Cell pool = new Cell(3, 64, 0);
        rig.block(3, 64, 0, WATER).block(3, 65, 0, LEAVES).block(3, 66, 0, STONE);
        rig.body.inventory(new Inventory(Map.of(DIRT, 16), 20));
        assertWadesIn(rig, rig.goTo(NavRig.standOn(pool.x(), pool.y(), pool.z())), pool, Set.of(new Cell(3, 65, 0)));
    }
}
