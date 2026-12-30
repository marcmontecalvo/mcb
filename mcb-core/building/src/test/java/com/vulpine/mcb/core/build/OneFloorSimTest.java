package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A body of a tall build finishes the floor it is at before it goes to another for a few blocks. On the live tower 61% of the
 * walking was from floor to floor and brought 17% of the blocks (December 30).
 */
class OneFloorSimTest {
    private static final String STONE = "minecraft:stone", BRICKS = "minecraft:bricks", WOOL = "minecraft:red_wool";
    private static final int DECK = 89;

    /** Eleven blocks of one kind were fetched from 32 blocks further down while there was a bagful of others on the floor (December 30). */
    @Test
    void whatTheBoxesOnItsFloorHoldGoesInBeforeItFetchesTheRestFromFarDown() {
        SimWorld w = new SimWorld();
        for (int x = -50; x <= 72; x++) for (int z = -6; z <= 14; z++) w.set(new Cell(x, 64, z), STONE);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < DECK - 64; x++) for (int z = 0; z < 3; z++) cells.put(new Cell(x, 65 + x, z), STONE);
        for (int x = DECK - 64; x <= 65; x++) for (int z = 0; z < 10; z++) cells.put(new Cell(x, DECK, z), STONE);
        cells.forEach(w::set);
        List<Cell> few = List.of(new Cell(34, DECK + 1, 1), new Cell(36, DECK + 1, 1), new Cell(38, DECK + 1, 1));
        for (Cell c : few) cells.put(c, WOOL);
        for (int x = 32; x < 56; x++) for (int z = 2; z < 9; z++) cells.put(new Cell(x, DECK + 1, z), BRICKS);
        w.set(new Cell(28, DECK, -3), STONE);
        Cell box = new Cell(28, DECK + 1, -3), low = new Cell(-6, 65, 4);
        w.putContainer(box, "minecraft:shulker_box[facing=up]", Map.of(BRICKS, 640));
        w.putContainer(low, "minecraft:shulker_box[facing=up]", Map.of(WOOL, 64));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box, low));
        b.rig.ledger.observe(box, Map.of(BRICKS, 640), 0, "a");
        b.rig.ledger.observe(low, Map.of(WOOL, 64), 0, "a");
        b.add("a", new Cell(28, DECK + 1, 4), Map.of("minecraft:iron_pickaxe", 1));
        b.start().run(j -> b.sim.body("a").inventory().count(WOOL) > 0, 12_000);
        assertTrue(b.sim.body("a").inventory().count(WOOL) > 0, "it goes down in the end " + b.job.snapshot());
        long laid = cells.entrySet().stream().filter(e -> e.getValue().equals(BRICKS) && BRICKS.equals(w.state(e.getKey()))).count();
        assertEquals(24 * 7, laid, "bricks laid before it went, at tick " + b.sim.tick());
    }

    @Test
    void theBoxesOnItsFloorComeBeforeThreeBlocksFarDown() {
        SimWorld w = new SimWorld();
        for (int x = -50; x <= 64; x++) for (int z = -6; z <= 14; z++) w.set(new Cell(x, 64, z), STONE);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < DECK - 64; x++) for (int z = 0; z < 3; z++) cells.put(new Cell(x, 65 + x, z), STONE); // the way up
        for (int x = DECK - 64; x <= 60; x++) for (int z = 0; z < 10; z++) cells.put(new Cell(x, DECK, z), STONE);
        cells.forEach(w::set);
        List<Cell> low = List.of(new Cell(-12, 65, 4), new Cell(-8, 65, 8), new Cell(-4, 65, 4));
        for (Cell c : low) cells.put(c, WOOL);
        for (int x = 32; x < 56; x++) for (int z = 2; z < 9; z++) cells.put(new Cell(x, DECK + 1, z), BRICKS);
        w.set(new Cell(28, DECK, -3), STONE);
        Cell box = new Cell(28, DECK + 1, -3);
        w.putContainer(box, "minecraft:shulker_box[facing=up]", Map.of(BRICKS, 640));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        b.rig.ledger.observe(box, Map.of(BRICKS, 640), 0, "a");
        b.add("a", new Cell(28, DECK + 1, 4), Map.of(WOOL, 3));
        b.start().run(j -> low.stream().anyMatch(c -> WOOL.equals(w.state(c))), 12_000);
        long laid = cells.entrySet().stream().filter(e -> e.getValue().equals(BRICKS) && BRICKS.equals(w.state(e.getKey()))).count();
        assertTrue(low.stream().anyMatch(c -> WOOL.equals(w.state(c))), "it goes down in the end " + b.job.snapshot());
        assertEquals(24 * 7, laid, "bricks laid before the first block far down, at tick " + b.sim.tick());
    }
}
