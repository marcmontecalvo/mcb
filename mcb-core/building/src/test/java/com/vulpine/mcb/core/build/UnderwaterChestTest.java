package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * End-to-end underwater chest looting scenarios in the full physics simulator: shallow dives, roofed shipwrecks,
 * submerged lid blockers, low-air surface refills, impossible-depth refusals vs gear/potions, and bedrock seals.
 */
class UnderwaterChestTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String STONE = "minecraft:stone";
    private static final String DIRT = "minecraft:dirt";
    private static final String WATER = "minecraft:water";
    private static final String BEDROCK = "minecraft:bedrock";

    /** Enclosed stone basin filled with water up to y=63, air above y=64, and wide dry stone shore on x=-8..-1. */
    private static SimWorld oceanWorld(int bedY) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-8, bedY - 1, -6), new Cell(12, 63, 6)), STONE);
        w.fill(Box.of(new Cell(0, bedY + 1, -4), new Cell(10, 63, 4)), WATER);
        w.fill(Box.of(new Cell(-8, 64, -6), new Cell(12, 69, 6)), "minecraft:air");
        return w;
    }

    private static Map<Cell, String> fourPlanksOnShore() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = -6; x <= -3; x++) cells.put(new Cell(x, 64, 3), PLANKS);
        return cells;
    }

    @Test
    void shallowUnderwaterChestIsLootedWithoutDrowning() {
        SimWorld w = oceanWorld(59);
        Cell chest = new Cell(4, 60, 0);
        w.putContainer(chest, "minecraft:chest[facing=north,type=single,waterlogged=true]", Map.of(PLANKS, 16));
        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanksOnShore()), BuildOptions.defaults(), List.of(chest));
        SimBody bot = b.add("b0", new Cell(-2, 64, 0), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(20.0, bot.vitals().health());
        assertEquals(List.of(), b.job.snapshot().get("unreachable_chests"));
    }

    @Test
    void roofedShipwreckChestAtDepth11IsLootedThroughDoorwayAndSurfacedSafely() {
        SimWorld w = oceanWorld(50);
        Set<Cell> cabinWalls = new HashSet<>();
        for (int x = 4; x <= 8; x++) {
            for (int z = -2; z <= 2; z++) {
                Cell floor = new Cell(x, 51, z);
                Cell roof = new Cell(x, 55, z);
                w.set(floor, PLANKS);
                w.set(roof, PLANKS);
                cabinWalls.add(floor);
                cabinWalls.add(roof);
                if (x == 4 || x == 8 || z == -2 || z == 2) {
                    for (int y = 52; y <= 54; y++) {
                        Cell c = new Cell(x, y, z);
                        if (x == 4 && z == 0 && (y == 52 || y == 53)) {
                            w.set(c, WATER);
                        } else {
                            w.set(c, PLANKS);
                            cabinWalls.add(c);
                        }
                    }
                }
            }
        }
        Cell chest = new Cell(7, 52, 0);
        w.putContainer(chest, "minecraft:chest[facing=west,type=single,waterlogged=true]", Map.of(PLANKS, 16));
        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanksOnShore()), BuildOptions.defaults(), List.of(chest));
        SimBody bot = b.add("b0", new Cell(-2, 64, 0), Map.of());
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(20.0, bot.vitals().health());
        for (Cell wall : cabinWalls) assertEquals(PLANKS, w.state(wall), "shipwreck intact: " + wall);
    }

    @Test
    void underwaterChestWithDirtLidBlockerIsClearedAndLooted() {
        SimWorld w = oceanWorld(57);
        Cell chest = new Cell(4, 58, 0);
        w.putContainer(chest, "minecraft:chest[facing=north,type=single,waterlogged=true]", Map.of(PLANKS, 16));
        Cell lid = chest.offset(0, 1, 0);
        w.set(lid, DIRT);
        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanksOnShore()), BuildOptions.defaults(), List.of(chest));
        SimBody bot = b.add("b0", new Cell(-2, 64, 0), Map.of());
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(20.0, bot.vitals().health());
        assertFalse(DIRT.equals(w.state(lid)), "dirt lid cleared: " + w.state(lid));
    }

    @Test
    void lowStartingAirRefillsAtSurfaceBeforeDivingToDepth10Chest() {
        SimWorld w = oceanWorld(52);
        Cell chest = new Cell(6, 53, 0);
        w.putContainer(chest, "minecraft:chest[facing=north,type=single,waterlogged=true]", Map.of(PLANKS, 16));
        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanksOnShore()), BuildOptions.defaults(), List.of(chest));
        SimBody bot = b.add("b0", new Cell(-2, 64, 0), Map.of());
        bot.setFeet(new Cell(1, 62, 0));
        bot.air(90);
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(20.0, bot.vitals().health());
    }

    @Test
    void impossibleDepthTrenchFailsCleanlyPlainAndSucceedsWithWaterBreathingOrRespirationThree() {
        SimWorld plainWorld = oceanWorld(35);
        Cell plainChest = new Cell(4, 36, 0);
        plainWorld.putContainer(plainChest, "minecraft:chest[facing=north,type=single,waterlogged=true]", Map.of(PLANKS, 16));
        SimBuild plain = new SimBuild(plainWorld, BuildRig.template(fourPlanksOnShore()), BuildOptions.defaults(), List.of(plainChest));
        SimBody plainBot = plain.add("b0", new Cell(-2, 64, 0), Map.of());
        plain.start();
        plain.run(4000);
        assertEquals(JobStatus.FAILED, plain.job.status(), String.valueOf(plain.job.snapshot()));
        assertEquals(20.0, plainBot.vitals().health());
        assertEquals(List.of(plainChest.text()), plain.job.snapshot().get("unreachable_chests"));
        assertTrue(plain.sim.hub().events(0).stream().anyMatch(e -> e.type().equals("job_chest_unreachable")));

        SimWorld wbWorld = oceanWorld(35);
        Cell wbChest = new Cell(4, 36, 0);
        wbWorld.putContainer(wbChest, "minecraft:chest[facing=north,type=single,waterlogged=true]", Map.of(PLANKS, 16));
        SimBuild wb = new SimBuild(wbWorld, BuildRig.template(fourPlanksOnShore()), BuildOptions.defaults(), List.of(wbChest));
        SimBody wbBot = wb.add("b0", new Cell(-2, 64, 0), Map.of())
            .vitals(new Vitals(20, 20, 20, 5, List.of(new Vitals.Effect("minecraft:water_breathing", 0, 6000))));
        wb.start();
        wb.run(8000);
        assertEquals(JobStatus.DONE, wb.job.status(), String.valueOf(wb.job.snapshot()));
        assertEquals(20.0, wbBot.vitals().health());

        SimWorld respWorld = oceanWorld(35);
        Cell respChest = new Cell(4, 36, 0);
        respWorld.putContainer(respChest, "minecraft:chest[facing=north,type=single,waterlogged=true]", Map.of(PLANKS, 16));
        SimBuild resp = new SimBuild(respWorld, BuildRig.template(fourPlanksOnShore()), BuildOptions.defaults(), List.of(respChest));
        SimBody respBot = resp.add("b0", new Cell(-2, 64, 0), Map.of()).oxygenBonus(3.0);
        resp.start();
        resp.run(8000);
        assertEquals(JobStatus.DONE, resp.job.status(), String.valueOf(resp.job.snapshot()));
        assertEquals(20.0, respBot.vitals().health());
    }

    @Test
    void bedrockSealedUnderwaterChestReportsShortfallWithoutDrowning() {
        SimWorld w = oceanWorld(57);
        Cell chest = new Cell(5, 58, 0);
        w.fill(Box.of(new Cell(4, 57, -1), new Cell(6, 59, 1)), BEDROCK);
        w.putContainer(chest, "minecraft:chest[facing=north,type=single,waterlogged=true]", Map.of(PLANKS, 16));
        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanksOnShore()), BuildOptions.defaults(), List.of(chest));
        SimBody bot = b.add("b0", new Cell(-2, 64, 0), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(20.0, bot.vitals().health());
        assertEquals(List.of(chest.text()), b.job.snapshot().get("unreachable_chests"));
    }
}
