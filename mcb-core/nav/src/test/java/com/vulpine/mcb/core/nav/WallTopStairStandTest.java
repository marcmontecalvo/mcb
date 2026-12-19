package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Inventory;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A stand cell that a teammate fills with a stair is no stand, and the walk finds that out at once. House-large run
 * 20261218T232742729399Z: the worker's stand was the wall top at (-12,71,67); bot 3 placed the template's bottom stair
 * (facing north) in it at tick 5175. The cell has a bottom slab's top (71.5) under the cell centre, so the goal set
 * kept it; but the stair's back step fills the south half of the cell above that, where a body at the centre stands,
 * so the search never had a stance there. It was a goal nothing could reach and, with scaffolding to place, nothing
 * could prove unreachable: two 10000-node searches (4 s each) with the body standing still, the second after the
 * first's partial route was thrown away. The terrain is every block the three bodies had placed by tick 5174
 * (x -22..-5, y 64..74, z 56..72) over flat ground at y 63.
 */
class WallTopStairStandTest {
    private static final String STAIR = "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]";
    private static final Inventory PACK = new Inventory(Map.of("minecraft:iron_pickaxe", 1, "minecraft:iron_axe", 1,
        "minecraft:scaffolding", 43, "minecraft:cooked_beef", 16), 36);

    private static NavRig site() {
        NavRig rig = NavRig.reaching();
        for (int x = -22; x <= -5; x++)
            for (int y = 64; y <= 76; y++)
                for (int z = 56; z <= 72; z++) rig.block(x, y, z, "minecraft:air");
        try (var in = new BufferedReader(new InputStreamReader(
            WallTopStairStandTest.class.getResourceAsStream("/terrain/house-large-wall-top-stairs.txt"), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] p = line.split(" ", 4);
                rig.block(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), p[3]);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        rig.floor(-22, -5, 56, 72, 64);
        rig.body.at(-10.5, 65.0, 64.5).onGround(true).inventory(PACK);
        return rig;
    }

    @Test
    void theStandCellWhileItIsAirIsWalkedTo() {
        NavRig rig = site();
        GoToAction walk = rig.goTo(NavRig.standOn(-12, 71, 67));
        rig.run(walk, 800);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(-12, rig.pose().cell().x());
        assertEquals(67, rig.pose().cell().z());
    }

    @Test
    void aStandCellAlreadyFilledWithAStairIsRefusedWithoutSearching() {
        NavRig rig = site();
        rig.block(-12, 71, 67, STAIR);
        GoToAction walk = rig.goTo(NavRig.standOn(-12, 71, 67));
        rig.run(walk, 800);
        assertEquals(Action.Status.FAILED, walk.status(), walk.detail());
        assertTrue(walk.detail().contains("unreachable"), walk.detail());
        assertTrue(rig.expanded() <= 50, () -> "expanded " + rig.expanded() + " " + rig.named("plan_finished"));
    }

    @Test
    void aStairPlacedOnTheStandWhileTheWalkIsUnderWayEndsItAtOnceToo() {
        NavRig rig = site();
        GoToAction walk = rig.goTo(NavRig.standOn(-12, 71, 67));
        for (int t = 0; t < 12 && walk.status() == Action.Status.RUNNING; t++) rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), "the walk was under way: " + walk.detail());
        int before = rig.expanded();
        rig.block(-12, 71, 67, STAIR);
        rig.run(walk, 800);
        assertEquals(Action.Status.FAILED, walk.status(), walk.detail());
        assertTrue(walk.detail().contains("unreachable"), walk.detail());
        assertTrue(rig.expanded() - before <= 50, () -> "expanded " + (rig.expanded() - before) + " " + rig.named("plan_finished"));
    }
}
