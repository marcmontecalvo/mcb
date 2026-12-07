package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
 * A stand under a hanging scaffold is reachable: scaffolding collides only with what is above it, so a body walks
 * under one at head height as a player does. House-large run 20261207T112155596344Z: the worker asked 153 times to
 * walk from (-4,69,67) one block west onto the birch floor at (-5,69,67), under scaffolding (bottom=true) at
 * (-5,70,67); every walk ended unreachable in one tick until the stall rule ended the details phase. The terrain is
 * that run's final map (x -9..0, y 66..74, z 62..71).
 */
class HangingScaffoldStandTest {
    private static NavRig attic() {
        NavRig rig = NavRig.reaching();
        // The run knew every cell here: air is air, not unknown (an unknown cell would pass any stand).
        for (int x = -9; x <= 0; x++)
            for (int y = 66; y <= 74; y++)
                for (int z = 62; z <= 71; z++) rig.block(x, y, z, "minecraft:air");
        try (var in = new BufferedReader(new InputStreamReader(
            HangingScaffoldStandTest.class.getResourceAsStream("/terrain/house-large-hanging-scaffold.txt"),
            StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] p = line.split(" ", 4);
                rig.block(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), p[3]);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        rig.floor(-9, 0, 62, 71, 66);
        return rig;
    }

    /** The run's pack: tools that break and scaffolding to place, so the search plans with edits as it did live. */
    private static final Inventory PACK = new Inventory(Map.of("minecraft:iron_pickaxe", 1, "minecraft:iron_axe", 1,
        "minecraft:iron_shovel", 2, "minecraft:scaffolding", 118, "minecraft:cooked_beef", 16), 36);

    @Test
    void aBodyStepsUnderAHangingScaffold() {
        NavRig rig = attic();
        rig.body.at(-3.80, 69.0, 67.19).onGround(true).inventory(PACK);
        GoToAction walk = rig.goTo(NavRig.standOn(-5, 69, 67));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }

    @Test
    void emptyHandedTheBodyStepsUnderItToo() {
        NavRig rig = attic();
        rig.body.at(-3.80, 69.0, 67.19).onGround(true);
        GoToAction walk = rig.goTo(NavRig.standOn(-5, 69, 67));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }
}
