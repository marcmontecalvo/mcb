package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.Vitals.Effect;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The scene a fight is planned in: the room to be lifted, the body's fall and who stands in the splash. */
class ScenesTest {
    private static final String STONE = "minecraft:stone";
    private static final Cell SELF = new Cell(8, 64, 0);
    private static final Point TARGET = new Point(0.5, 64, 0.5);
    private static final WindLift TABLE = WindLiftTest.fixture();

    /** Flat ground to y 63 with air above; {@code ceiling} (a y), when given, closes the column over SELF. */
    private static WorldView flat(Integer ceiling) {
        Map<Cell, String> cells = new HashMap<>();
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                for (int y = 55; y < 90; y++) cells.put(new Cell(x, y, z), y <= 63 ? STONE : "minecraft:air");
            }
        }
        if (ceiling != null) cells.put(new Cell(SELF.x(), ceiling, SELF.z()), STONE);
        return cells::get;
    }

    @Test
    void theBodyFallsAsItsVitalsSay() {
        Vitals hurt = new Vitals(13, 20, 20, 5, List.of(new Effect("minecraft:resistance", 1, 600), new Effect("minecraft:slow_falling", 0, 100)), 4, 0);
        FallDamage.Body body = Scenes.fallBody(hurt);
        assertEquals(13, body.health(), 1e-9);
        assertEquals(4, body.absorption(), 1e-9);
        assertEquals(2, body.resistance());
        assertTrue(body.slowFalling());
        assertEquals(FallDamage.SAFE_FALL, body.safeFall(), 1e-9);
    }

    @Test
    void aBodyWithNoEffectsHasNoResistanceAndFallsFast() {
        FallDamage.Body body = Scenes.fallBody(Vitals.FULL);
        assertEquals(0, body.resistance());
        assertFalse(body.slowFalling());
        assertEquals(20, body.hitPoints(), 1e-9);
    }

    @Test
    void openSkyGivesTheTablesLaunchAndTheFloor() {
        Scene scene = Scenes.base(flat(null), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE);
        assertNotNull(scene.launch());
        assertEquals(TABLE.planningPeak(), scene.launch().peak(), 1e-9);
        assertEquals(6, scene.healthFloor(), 1e-9);
        assertNull(scene.target());
        assertTrue(scene.survives(4));
    }

    @Test
    void aCeilingWithinTheRiseLeavesNoLaunch() {
        // peak 7 + 1.8 tall: the head reaches y 64 + 8.8, so a block at y 72 (feet + 8) is in the way
        assertNull(Scenes.base(flat(72), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE).launch());
    }

    @Test
    void aCeilingJustPastTheRiseLeavesTheLaunch() {
        assertNotNull(Scenes.base(flat(73), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE).launch());
    }

    @Test
    void anUnknownCellAboveCountsAsBlocked() {
        Map<Cell, String> cells = new HashMap<>();
        for (int y = 55; y < 66; y++) cells.put(new Cell(SELF.x(), y, SELF.z()), y <= 63 ? STONE : "minecraft:air");
        assertNull(Scenes.base(cells::get, SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE).launch());
    }

    @Test
    void theCommittedTableIsTheDefault() {
        Scene scene = Scenes.base(flat(null), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla());
        assertEquals(WindLift.vanilla().planningPeak(), scene.launch().peak(), 1e-9);
    }

    @Test
    void aTargetAndTeammatesJoinTheBaseScene() {
        Point mate = new Point(1.5, 64, 0.5);
        Scene scene = Scenes.base(flat(null), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE).at(TARGET, List.of(mate));
        assertEquals(TARGET, scene.target());
        assertEquals(List.of(mate), scene.teammates());
        assertTrue(scene.crowded());
        assertNotNull(scene.launch());
    }

    @Test
    void aMateOutsideTheSplashDoesNotCrowd() {
        Scene scene = Scenes.base(flat(null), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE).at(TARGET, List.of(new Point(6.5, 64, 0.5)));
        assertFalse(scene.crowded());
    }

    @Test
    void aBodyAtItsFloorCannotSurviveAFall() {
        Scene scene = Scenes.base(flat(null), SELF, new Vitals(7, 20, 20, 5), 6, Burrow.Knowledge.vanilla(), TABLE);
        assertFalse(scene.survives(8));
    }

    @Test
    void aSmashIsWantedOnlyWithAMaceAndACharge() {
        assertTrue(Scenes.wanted(new Inventory(Map.of("minecraft:mace", 1, "minecraft:wind_charge", 4), 10)));
        assertFalse(Scenes.wanted(new Inventory(Map.of("minecraft:mace", 1), 10)));
        assertFalse(Scenes.wanted(new Inventory(Map.of("minecraft:wind_charge", 4, "minecraft:iron_sword", 1), 10)));
    }
}
