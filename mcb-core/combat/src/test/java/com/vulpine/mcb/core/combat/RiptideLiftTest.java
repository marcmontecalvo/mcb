package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.sim.physics.PhysicsWorld;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** The Riptide lift's heights, fixed to what the simulator's Riptide throw reaches straight up out of deep water. */
class RiptideLiftTest {
    /** Blocks above the throw's feet the body reaches, thrown straight up from a pool of water. */
    private static double simulatedPeak(int level) {
        MemoryWorld world = new MemoryWorld();
        world.fill(new Box(new Cell(-8, 150, -8), new Cell(40, 199, 8)), "minecraft:water");
        PlayerPhysics p = new PlayerPhysics(new PhysicsWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()), .5, 199.5, .5);
        p.pitch(-90);
        p.tick(Controls.STOP);
        p.gliding().riptide(level);
        double start = p.y(), top = start;
        for (int t = 0, past = 0; t < 200 && past < 4; t++, past++) {
            p.tick(Controls.STOP);
            if (p.y() > top) {
                top = p.y();
                past = 0;
            }
        }
        return top - start;
    }

    @Test
    void theTableMatchesTheSimulatorAtEveryLevel() {
        for (int level = 1; level <= 3; level++) {
            assertEquals(simulatedPeak(level), Weapons.riptidePeak(level), 0.01, "level " + level);
        }
    }

    @Test
    void noLevelNoLift() {
        assertEquals(0, Weapons.riptidePeak(0));
        assertEquals(0, Weapons.riptidePeak(-1));
    }

    @Test
    void aHigherLevelRisesHigher() {
        assertTrue(Weapons.riptidePeak(2) > Weapons.riptidePeak(1));
        assertTrue(Weapons.riptidePeak(3) > Weapons.riptidePeak(2));
    }

    @Test
    void aLevelPastTheEnchantmentTableIsTheHighest() {
        assertEquals(Weapons.riptidePeak(3), Weapons.riptidePeak(4));
    }
}
