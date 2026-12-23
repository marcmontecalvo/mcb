package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.vulpine.mcb.core.build.rules.CellData;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Blocks that are placed from one exact item (a patterned banner, a pot with sherds), end to end in the simulator. */
class ExactItemsSimTest {
    private static final String BRICKS = "minecraft:stone_bricks", BANNER = "minecraft:blue_banner", POT = "minecraft:decorated_pot";
    private static final String PATTERNED = BANNER + "{\"minecraft:banner_patterns\":[{\"color\":\"white\",\"pattern\":\"minecraft:border\"}]}";
    private static final String SHERDS = POT + "{\"minecraft:pot_decorations\":{\"front\":\"minecraft:angler_pottery_sherd\"}}";
    private static final Cell CHEST = new Cell(-4, 65, -4), PLAIN = new Cell(0, 66, 0), FLAG = new Cell(2, 66, 0), JAR = new Cell(4, 66, 0);

    private static SimBuild build(int bodies, Map<String, Integer> chest) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", chest);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 4; x++) cells.put(new Cell(x, 65, 0), BRICKS);
        cells.put(PLAIN, BANNER + "[rotation=0]");
        cells.put(FLAG, BANNER + "[rotation=0]");
        cells.put(JAR, POT + "[cracked=false,facing=north,waterlogged=false]");
        SimBuild b = new SimBuild(w, BuildRig.template(cells, Map.of(FLAG, new CellData(List.of(), PATTERNED, null),
            JAR, new CellData(List.of(), SHERDS, null))), BuildOptions.defaults(), List.of(CHEST));
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of());
        b.start();
        return b;
    }

    @Test
    void eachBlockIsPlacedFromItsOwnItem() {
        for (int bodies = 1; bodies <= 2; bodies++) {
            SimBuild b = build(bodies, Map.of(BRICKS, 5, BANNER, 1, PATTERNED, 1, SHERDS, 1));
            b.run(4000);
            assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        }
    }

    @Test
    void aPlainOneIsNoStandInAndThePatternedOneIsLeftForTheOwner() {
        SimBuild b = build(1, Map.of(BRICKS, 5, BANNER, 4, SHERDS, 1));
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", b.sim.world().state(FLAG));
        assertEquals(List.of(Map.of("cell", FLAG.text(), "item", PATTERNED, "count", 1)), b.job.snapshot().get("special_left"));
    }

    /** A missing banner keeps no door out, and what stands on a missing pot is left with it, named. */
    @Test
    void whatIsMissingHoldsUpNothingElse() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(BRICKS, 5, "minecraft:oak_door", 1, "minecraft:red_carpet", 1));
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 4; x++) cells.put(new Cell(x, 65, 0), BRICKS);
        String door = "minecraft:oak_door[facing=north,half=%s,hinge=left,open=false,powered=false]";
        Cell rug = JAR.offset(0, 1, 0);
        cells.put(PLAIN, door.formatted("lower"));
        cells.put(PLAIN.offset(0, 1, 0), door.formatted("upper"));
        cells.put(FLAG, BANNER + "[rotation=0]");
        cells.put(JAR, POT + "[cracked=false,facing=north,waterlogged=false]");
        cells.put(rug, "minecraft:red_carpet");
        SimBuild b = new SimBuild(w, BuildRig.template(cells, Map.of(FLAG, new CellData(List.of(), PATTERNED, null),
            JAR, new CellData(List.of(), SHERDS, null))), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:oak_door", com.vulpine.mcb.core.world.BlockState.name(w.state(PLAIN)));
        assertEquals("minecraft:air", w.state(JAR));
        assertEquals("minecraft:air", w.state(rug));
        assertEquals(List.of(rug.text()), b.job.snapshot().get("special_held"));
    }

    @Test
    void anItemBroughtWhileTheCrewWorksIsStillUsed() {
        SimBuild b = build(1, Map.of(BRICKS, 5, BANNER, 1, SHERDS, 1));
        b.run(40);
        b.sim.world().putContainer(CHEST, "minecraft:chest", Map.of(BRICKS, 5, BANNER, 1, SHERDS, 1, PATTERNED, 1));
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(), b.job.snapshot().get("special_left"));
    }

    @Test
    void thePatternedOneIsNotSpentWhereAPlainOneBelongs() {
        SimBuild b = build(1, Map.of(BRICKS, 5, PATTERNED, 2, SHERDS, 1));
        b.run(4000);
        assertNotEquals(JobStatus.DONE, b.job.status());
        assertEquals("minecraft:air", b.sim.world().state(PLAIN));
    }
}
