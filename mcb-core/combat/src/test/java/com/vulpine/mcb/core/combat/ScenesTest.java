package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.WindLift;
import com.vulpine.mcb.core.body.FightOrder.Lift;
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
    /** A fixed table: the committed one changes whenever the measurement is rerun. */
    private static final WindLift TABLE = new WindLift(true, 8, Map.of(WindLift.Method.STAND, 5.0, WindLift.Method.JUMP, 7.0, WindLift.Method.SPRINT_JUMP, 7.5));
    private static final List<Scene.Launch> BOTH = List.of(new Scene.Launch(Lift.WIND, 7), new Scene.Launch(Lift.WIND_STAND, 5));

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
    void openSkyGivesTheTablesLaunchesAndTheFloor() {
        Scene scene = Scenes.base(flat(null), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE);
        assertEquals(BOTH, scene.launches());
        assertEquals(6, scene.healthFloor(), 1e-9);
        assertNull(scene.target());
    }

    private static List<Scene.Launch> under(int ceiling) {
        return Scenes.base(flat(ceiling), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE).launches();
    }

    @Test
    void aCeilingWithinTheHighRiseLeavesTheLowLaunch() {
        // peak 7 + 1.8 tall: the head reaches y 64 + 8.8, so a block at y 72 (feet + 8) is in the way; one at y 73 is not
        assertEquals(List.of(new Scene.Launch(Lift.WIND_STAND, 5)), under(72));
        assertEquals(BOTH, under(73));
    }

    @Test
    void aCeilingWithinTheLowRiseLeavesNoLaunch() {
        // peak 5 + 1.8 tall: y 64 + 6.8
        assertEquals(List.of(), under(70));
        assertEquals(1, under(71).size());
    }

    @Test
    void anUnknownCellAboveCountsAsBlocked() {
        Map<Cell, String> cells = new HashMap<>();
        for (int y = 55; y < 66; y++) cells.put(new Cell(SELF.x(), y, SELF.z()), y <= 63 ? STONE : "minecraft:air");
        assertEquals(List.of(), Scenes.base(cells::get, SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE).launches());
    }

    @Test
    void theCommittedTableIsTheDefault() {
        Scene scene = Scenes.base(flat(null), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla());
        assertEquals(WindLift.vanilla().peak(Lift.WIND), scene.launches().getFirst().peak(), 1e-9);
    }

    @Test
    void aTargetAndTeammatesJoinTheBaseScene() {
        Point mate = new Point(1.5, 64, 0.5);
        Scene scene = Scenes.base(flat(null), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE).at(TARGET, List.of(mate));
        assertEquals(TARGET, scene.target());
        assertEquals(List.of(mate), scene.teammates());
        assertTrue(scene.crowded());
        assertEquals(BOTH, scene.launches());
    }

    @Test
    void aMateOutsideTheSplashDoesNotCrowd() {
        Scene scene = Scenes.base(flat(null), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE).at(TARGET, List.of(new Point(6.5, 64, 0.5)));
        assertFalse(scene.crowded());
    }

    private static Scene facing(double targetY, double health) {
        return Scenes.base(flat(null), SELF, new Vitals(health, 20, 20, 5), 6, Burrow.Knowledge.vanilla(), TABLE)
                .at(new Point(0.5, targetY, 0.5), List.of());
    }

    @Test
    void onlyTheDropBelowTheLaunchIsAMissesFall() {
        // the game takes a wind charge's rise back: a landing level with the launch or above it costs nothing
        assertEquals(0, facing(64, 20).drop(), 1e-9);
        assertEquals(0, facing(66, 20).drop(), 1e-9);
        assertEquals(5, facing(59, 20).drop(), 1e-9);
        assertEquals(0, Scenes.base(flat(null), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE).drop(), 1e-9);
    }

    @Test
    void aHurtBodySurvivesAMissOnTheLevelAndNotOneFarBelow() {
        assertTrue(facing(64, 7).survivesMiss());
        assertFalse(facing(56, 7).survivesMiss());
        assertTrue(facing(56, 20).survivesMiss());
    }

    @Test
    void theFallEndsAtTheTargetsFooting() {
        Scene.Launch high = new Scene.Launch(Lift.WIND, 7);
        assertEquals(7, facing(64, 20).fall(high), 1e-9);
        assertEquals(10, facing(61, 20).fall(high), 1e-9);
        assertEquals(5, facing(66, 20).fall(high), 1e-9);
    }

    @Test
    void aSmashIsWantedOnlyWithAMaceAndACharge() {
        assertTrue(Scenes.wanted(new Inventory(Map.of("minecraft:mace", 1, "minecraft:wind_charge", 4), 10)));
        assertFalse(Scenes.wanted(new Inventory(Map.of("minecraft:mace", 1), 10)));
        assertFalse(Scenes.wanted(new Inventory(Map.of("minecraft:wind_charge", 4, "minecraft:iron_sword", 1), 10)));
    }
}
