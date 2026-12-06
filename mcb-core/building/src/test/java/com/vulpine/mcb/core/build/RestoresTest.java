package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ground the job's own walks dug out round the house is put back, as a player fills the holes they made. */
class RestoresTest {
    static final String STONE = "minecraft:stone";
    static final String COBBLE = "minecraft:cobblestone";
    static final String DIRT = "minecraft:dirt";
    static final String GRASS = "minecraft:grass_block";
    static final String PLANKS = "minecraft:oak_planks";

    final MemoryWorld world = new MemoryWorld();
    final Template template = BuildRig.template(Map.of(new Cell(0, 65, 0), PLANKS));
    final BuildBoard board;
    final Restores restores;

    RestoresTest() {
        world.fill(Box.of(new Cell(-12, 60, -12), new Cell(12, 64, 12)), STONE);
        board = new BuildBoard(template, Facts.vanilla(), world, BuildBoard.watchBox(template, 6));
        restores = new Restores(board, Site.of(template, 1));
    }

    /** A settled walk of the job that broke these cells (their state before), which now stand open. */
    ActionHandle walk(Map<Cell, String> broke) {
        ActionHandle h = new ActionHandle();
        restores.watch(h);
        broke.forEach((c, was) -> {
            h.broke(c, was);
            world.set(c, BlockState.AIR);
        });
        h.done("arrived");
        return h;
    }

    Restores.Due due(Object... stock) {
        restores.review();
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < stock.length; i += 2) m.put((String) stock[i], (Integer) stock[i + 1]);
        return restores.due(m, template);
    }

    @Test
    void aHoleAWalkDugIsFilledWithTheBlockItWas() {
        Cell hole = new Cell(4, 64, 4);
        walk(Map.of(hole, DIRT));
        Restores.Due due = due(DIRT, 3);
        assertEquals(1, due.tasks().size());
        BuildTask t = due.tasks().getFirst();
        assertEquals(BuildTask.Kind.PLACE, t.kind());
        assertEquals(hole, t.cell());
        assertEquals(DIRT, t.state());
        assertEquals(DIRT, t.item());
        assertEquals(Map.of(DIRT, 1), t.cost());
        assertFalse(t.permanent());
        assertEquals(Map.of(DIRT, 1), due.need());
        assertEquals(Map.of(), due.unrestored());
        assertTrue(restores.open());
    }

    @Test
    void stoneComesBackAsTheCobblestoneItDrops() {
        walk(Map.of(new Cell(4, 63, 4), STONE));
        assertEquals(COBBLE, due(COBBLE, 5).tasks().getFirst().state());
    }

    @Test
    void grassComesBackAsDirt() {
        walk(Map.of(new Cell(4, 64, 4), GRASS));
        assertEquals(DIRT, due(DIRT, 1).tasks().getFirst().state());
    }

    @Test
    void theBlockItselfIsPreferredToWhatItDrops() {
        walk(Map.of(new Cell(4, 63, 4), STONE));
        assertEquals(STONE, due(COBBLE, 1, STONE, 1).tasks().getFirst().state());
    }

    @Test
    void naturalGroundTakesAFillerWhenNeitherItNorItsDropIsHeld() {
        walk(Map.of(new Cell(4, 63, 4), STONE));
        assertEquals(DIRT, due(DIRT, 2).tasks().getFirst().state(), "under the ground, soil when no stone is held");
    }

    @Test
    void aBuiltBlockIsNeverReplacedByFiller() {
        walk(Map.of(new Cell(4, 64, 4), "minecraft:stone_bricks"));
        Restores.Due due = due(DIRT, 4);
        assertEquals(List.of(), due.tasks());
        assertEquals(Map.of(new Cell(4, 64, 4), "not held: minecraft:stone_bricks"), due.unrestored());
    }

    @Test
    void withNothingToPutBackTheHoleIsNamed() {
        Cell hole = new Cell(4, 63, 4);
        walk(Map.of(hole, STONE));
        Restores.Due due = due();
        assertEquals(List.of(), due.tasks());
        assertEquals(Map.of(), due.need());
        assertEquals(Map.of(hole, "not held: minecraft:stone"), due.unrestored());
        assertTrue(restores.open());
    }

    @Test
    void holesGoBackBottomFirstWhileTheStockLasts() {
        Cell low = new Cell(3, 63, 3), high = new Cell(3, 64, 3);
        walk(Map.of(high, STONE, low, STONE));
        Restores.Due due = due(COBBLE, 1);
        assertEquals(List.of(low), due.tasks().stream().map(BuildTask::cell).toList());
        assertEquals(Map.of(high, "not held: minecraft:stone"), due.unrestored());
    }

    @Test
    void onlyGroundOutsideTheHouseAndItsClearedSiteIsPutBack() {
        walk(Map.of(
            new Cell(0, 65, 0), PLANKS, // the house's own cell
            new Cell(1, 65, 1), DIRT, // above the ground of the site, which site prep clears
            new Cell(5, 65, 5), "minecraft:oak_leaves",
            new Cell(6, 65, 6), "minecraft:oak_log",
            new Cell(-5, 65, 5), "minecraft:short_grass",
            new Cell(40, 64, 40), STONE)); // outside the job's box
        Restores.Due due = due(DIRT, 9, COBBLE, 9, PLANKS, 9, "minecraft:oak_log", 9);
        assertEquals(List.of(), due.tasks());
        assertEquals(Map.of(), due.unrestored());
        assertFalse(restores.open());
    }

    /** A way cut through a wall or a hillside above the ground is a passage the crew uses, not a pit: it stays. */
    @Test
    void aPassageCutAboveTheGroundStaysOpen() {
        walk(Map.of(new Cell(4, 65, 0), DIRT, new Cell(4, 66, 0), DIRT));
        Restores.Due due = due(DIRT, 9);
        assertEquals(List.of(), due.tasks());
        assertFalse(restores.open());
    }

    @Test
    void aHoleSomethingElseFilledNeedsNothing() {
        Cell hole = new Cell(4, 64, 4);
        walk(Map.of(hole, DIRT));
        world.set(hole, COBBLE);
        assertEquals(List.of(), due(DIRT, 1).tasks());
        assertFalse(restores.open());
    }

    @Test
    void aHoleOfUnknownStateIsNotJudged() {
        Cell hole = new Cell(4, 64, 4);
        walk(Map.of(hole, DIRT));
        world.unload(hole);
        Restores.Due due = due(DIRT, 1);
        assertEquals(List.of(), due.tasks());
        assertEquals(Map.of(), due.unrestored());
        assertFalse(restores.open());
    }

    @Test
    void aRunningWalkIsReadOnlyOnceItSettlesAndAFailedOneCountsToo() {
        Cell a = new Cell(4, 64, 4), b = new Cell(5, 64, 4);
        ActionHandle running = new ActionHandle();
        restores.watch(running);
        running.broke(a, DIRT);
        world.set(a, BlockState.AIR);
        long v = restores.version();
        assertEquals(List.of(), due(DIRT, 4).tasks());
        assertEquals(v, restores.version());
        running.fail("unreachable", "");
        ActionHandle failed = new ActionHandle();
        restores.watch(failed);
        failed.broke(b, DIRT);
        world.set(b, BlockState.AIR);
        failed.fail("stuck", "");
        assertEquals(List.of(a, b), due(DIRT, 4).tasks().stream().map(BuildTask::cell).toList());
        long after = restores.version();
        assertTrue(after > v);
        restores.review();
        assertEquals(after, restores.version(), "a walk is read once");
    }

    @Test
    void theFirstStateSeenIsTheOneItHad() {
        Cell hole = new Cell(4, 64, 4);
        walk(Map.of(hole, GRASS));
        walk(Map.of(hole, "minecraft:air"));
        assertEquals(DIRT, due(DIRT, 1).tasks().getFirst().state());
    }
}
