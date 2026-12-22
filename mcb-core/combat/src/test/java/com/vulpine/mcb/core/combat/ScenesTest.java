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
    void wornFeatherFallingSoftensTheFallTheSceneIsPlannedWith() {
        int boots = FallDamage.protection(List.of(Map.of("minecraft:feather_falling", 4)));
        FallDamage.Body bare = Scenes.fallBody(Vitals.FULL, 0);
        FallDamage.Body shod = Scenes.fallBody(Vitals.FULL, boots);
        assertEquals(12, shod.protection());
        assertTrue(FallDamage.damage(20, null, shod) < FallDamage.damage(20, null, bare));
        Scenes.Gear gear = new Scenes.Gear(OVERWORLD, true, false, boots);
        assertEquals(boots, Scenes.base(flat(null), SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE, carrying(Map.of()), gear).body().protection());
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

    private static final String BUCKET = "minecraft:water_bucket", ROCKET = "minecraft:firework_rocket", OVERWORLD = "minecraft:overworld";

    private static Inventory carrying(Map<String, Integer> counts, Inventory.Stack... stacks) {
        return new Inventory(counts, 10, Map.of(), List.of(stacks));
    }

    private static Inventory trident(int riptide, boolean bucket) {
        Map<String, Integer> counts = bucket ? Map.of("minecraft:trident", 1, BUCKET, 1) : Map.of("minecraft:trident", 1);
        return carrying(counts, new Inventory.Stack(0, "minecraft:trident", 1, null, List.of(), Map.of("minecraft:riptide", riptide)));
    }

    private static List<Lift> lifts(WorldView world, Inventory carried, Scenes.Gear gear) {
        return Scenes.base(world, SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE, carried, gear).launches().stream().map(Scene.Launch::lift).toList();
    }

    private static Scene.Launch launch(WorldView world, Inventory carried, Scenes.Gear gear, Lift lift) {
        return Scenes.base(world, SELF, Vitals.FULL, 6, Burrow.Knowledge.vanilla(), TABLE, carried, gear).launches().stream()
                .filter(l -> l.lift() == lift).findFirst().orElseThrow();
    }

    private static final Scenes.Gear WORN = new Scenes.Gear(OVERWORLD, true, false);

    @Test
    void aBodyThatCarriesNothingGetsOnlyTheWindLaunches() {
        assertEquals(List.of(Lift.WIND, Lift.WIND_STAND), lifts(flat(null), carrying(Map.of()), WORN));
    }

    @Test
    void aDiveNeedsTheElytraARocketAndTheWaterBucket() {
        Inventory all = carrying(Map.of(BUCKET, 1, ROCKET, 3));
        assertTrue(lifts(flat(null), all, WORN).contains(Lift.DIVE));
        assertFalse(lifts(flat(null), carrying(Map.of(ROCKET, 3)), WORN).contains(Lift.DIVE), "no bucket, no cushion for a miss");
        assertFalse(lifts(flat(null), carrying(Map.of(BUCKET, 1)), WORN).contains(Lift.DIVE), "no rocket");
        assertFalse(lifts(flat(null), all, new Scenes.Gear(OVERWORLD, false, false)).contains(Lift.DIVE), "no elytra on");
    }

    @Test
    void theDiveClimbsAsFarAsTheSkyAllowsUpToOneRocketsFlight() {
        Inventory all = carrying(Map.of(BUCKET, 1, ROCKET, 3));
        // flat() is open from y 66 to 89: 24 cells of room, under a rocket's 40.1
        assertEquals(24, launch(flat(null), all, WORN, Lift.DIVE).peak(), 1e-9);
        Map<Cell, String> tall = new HashMap<>();
        for (int y = 55; y < 130; y++) tall.put(new Cell(SELF.x(), y, SELF.z()), y <= 63 ? STONE : "minecraft:air");
        assertEquals(40.1, launch(tall::get, all, WORN, Lift.DIVE).peak(), 1e-9);
    }

    @Test
    void indoorsAndInCavesThereIsNoRoomToDive() {
        Inventory all = carrying(Map.of(BUCKET, 1, ROCKET, 3));
        assertFalse(lifts(flat(75), all, WORN).contains(Lift.DIVE), "a ceiling 11 up: under the dive's 12 block minimum");
        assertTrue(lifts(flat(78), all, WORN).contains(Lift.DIVE));
    }

    @Test
    void waterCannotBePlacedInTheNetherSoTheBucketIsNoCushionThere() {
        Inventory all = carrying(Map.of(BUCKET, 1, ROCKET, 3));
        Scenes.Gear nether = new Scenes.Gear("minecraft:the_nether", true, false);
        assertEquals(List.of(Lift.WIND, Lift.WIND_STAND), lifts(flat(null), all, nether));
        assertTrue(lifts(flat(null), all, new Scenes.Gear("minecraft:the_end", true, false)).contains(Lift.DIVE));
    }

    @Test
    void aRiptideNeedsTheEnchantedTridentWaterUnderfootAndTheBucket() {
        Scenes.Gear wet = new Scenes.Gear(OVERWORLD, false, true);
        assertTrue(lifts(flat(null), trident(1, true), wet).contains(Lift.RIPTIDE));
        assertFalse(lifts(flat(null), trident(1, true), WORN).contains(Lift.RIPTIDE), "dry: a Riptide throw goes nowhere");
        assertFalse(lifts(flat(null), trident(1, false), wet).contains(Lift.RIPTIDE), "no bucket");
        assertFalse(lifts(flat(null), trident(0, true), wet).contains(Lift.RIPTIDE), "no Riptide on the trident");
    }

    @Test
    void theRiptideRisesAsHighAsItsLevelDoesAndNeedsThatMuchRoom() {
        Scenes.Gear wet = new Scenes.Gear(OVERWORLD, false, true);
        assertEquals(Weapons.riptidePeak(2), launch(flat(null), trident(2, true), wet, Lift.RIPTIDE).peak(), 1e-9);
        // level 3 peaks at 30.16 + 1.8: more than flat()'s 24 cells of sky
        assertFalse(lifts(flat(null), trident(3, true), wet).contains(Lift.RIPTIDE));
        // level 1 (9.57 + 1.8) under a ceiling at y 75 still fits: top = 64 + 11
        assertTrue(lifts(flat(76), trident(1, true), wet).contains(Lift.RIPTIDE));
        assertFalse(lifts(flat(74), trident(1, true), wet).contains(Lift.RIPTIDE));
        assertFalse(lifts(flat(null), trident(1, true), new Scenes.Gear("minecraft:the_nether", false, true)).contains(Lift.RIPTIDE));
    }

    @Test
    void aSmashIsWantedWithAMaceAndAChargeOrABucket() {
        assertTrue(Scenes.wanted(new Inventory(Map.of("minecraft:mace", 1, BUCKET, 1), 10)));
    }

    @Test
    void aSmashIsWantedOnlyWithAMaceAndACharge() {
        assertTrue(Scenes.wanted(new Inventory(Map.of("minecraft:mace", 1, "minecraft:wind_charge", 4), 10)));
        assertFalse(Scenes.wanted(new Inventory(Map.of("minecraft:mace", 1), 10)));
        assertFalse(Scenes.wanted(new Inventory(Map.of("minecraft:wind_charge", 4, "minecraft:iron_sword", 1), 10)));
    }

    private static Inventory diver(int riptide, boolean bucket, boolean mace) {
        Map<String, Integer> counts = new HashMap<>(Map.of("minecraft:trident", 1));
        if (bucket) counts.put(BUCKET, 1);
        if (mace) counts.put("minecraft:mace", 1);
        return carrying(counts, new Inventory.Stack(0, "minecraft:trident", 1, null, List.of(), Map.of("minecraft:riptide", riptide)));
    }

    /** {@link #flat} with a pool: water at y 62..63 on the given columns, open air over it. */
    private static WorldView pooled(Cell... columns) {
        WorldView ground = flat(null);
        Map<Cell, String> water = new HashMap<>();
        for (Cell c : columns) {
            water.put(new Cell(c.x(), 63, c.z()), "minecraft:water[level=0]");
            water.put(new Cell(c.x(), 62, c.z()), "minecraft:water[level=0]");
        }
        return cell -> water.containsKey(cell) ? water.get(cell) : ground.state(cell);
    }

    @Test
    void aBodyWadesInOnlyWhenItCarriesTheWholeRiptideKitAndIsDry() {
        Scenes.Gear dry = new Scenes.Gear(OVERWORLD, false, false);
        assertTrue(Scenes.wading(diver(1, true, true), dry));
        assertFalse(Scenes.wading(diver(1, true, true), new Scenes.Gear(OVERWORLD, false, true)), "already wet");
        assertFalse(Scenes.wading(diver(1, false, true), dry), "no bucket for the landing");
        assertFalse(Scenes.wading(diver(0, true, true), dry), "no Riptide on the trident");
        assertFalse(Scenes.wading(diver(1, true, false), dry), "Riptide only opens a mace smash");
        assertFalse(Scenes.wading(diver(1, true, true), new Scenes.Gear("minecraft:the_nether", false, false)), "no water in the Nether");
    }

    @Test
    void theNearestWaterIsTheClosestPoolColumnWithOpenAirOverIt() {
        Cell near = new Cell(SELF.x() + 3, 63, SELF.z());
        Cell far = new Cell(SELF.x() - 6, 63, SELF.z());
        assertEquals(near, Scenes.nearestWater(pooled(far, near), SELF, 10));
        assertNull(Scenes.nearestWater(pooled(far), SELF, 4), "out of reach");
        assertNull(Scenes.nearestWater(flat(null), SELF, 10), "no water at all");
        assertNull(Scenes.nearestWater(cell -> null, SELF, 10), "unloaded ground");
    }

    @Test
    void waterUnderASolidRoofIsNotAPlaceToWadeIn() {
        Cell pool = new Cell(SELF.x() + 3, 63, SELF.z());
        WorldView open = pooled(pool);
        WorldView roofed = cell -> cell.equals(new Cell(pool.x(), 64, pool.z())) ? STONE : open.state(cell);
        assertEquals(pool, Scenes.nearestWater(open, SELF, 10));
        assertNull(Scenes.nearestWater(roofed, SELF, 10));
    }
}
