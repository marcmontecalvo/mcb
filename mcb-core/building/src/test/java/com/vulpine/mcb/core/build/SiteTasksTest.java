package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.site.SiteRules;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What the site phase asks for, read from small hand-made worlds: a 3x3 floor of planks at y=65 on stone
 * ground (y=64), so the site is x,z -1..3 (margin 1), ground 64, top 65.
 */
class SiteTasksTest {
    static final String LOG = "minecraft:oak_log[axis=y]";
    static final String LEAVES = "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]";
    static final String DIRT = "minecraft:dirt";
    static final String STONE = "minecraft:stone";

    static SimWorld ground() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-8, 50, -8), new Cell(12, 64, 12)), STONE);
        return w;
    }

    static SiteTasks site() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) cells.put(new Cell(x, 65, z), "minecraft:oak_planks");
        return new SiteTasks(BuildRig.template(cells), 1, Set.of());
    }

    static SiteTasks.Result eval(SimWorld w, Map<String, Integer> stock) {
        return site().evaluate(w, Set.of(), Set.of(), Map.of(), stock, t -> false, 0);
    }

    static List<Cell> cells(SiteTasks.Result r, BuildTask.Kind kind) {
        List<Cell> out = new ArrayList<>();
        for (BuildTask t : r.pool().tasks()) if (t.kind() == kind) out.add(t.cell());
        return out;
    }

    @Test
    void aLevelSiteIsReadyWithNothingToDo() {
        SiteTasks.Result r = eval(ground(), Map.of());
        assertTrue(r.audit().ready());
        assertTrue(r.pool().tasks().isEmpty());
    }

    @Test
    void aTreeInTheFootprintIsFelledWholeBeforeAnythingElse() {
        SimWorld w = ground();
        for (int y = 65; y <= 68; y++) w.set(new Cell(-1, y, 3), LOG);
        w.set(new Cell(0, 67, 3), LEAVES);
        w.set(new Cell(-1, 69, 3), LEAVES);
        w.set(new Cell(2, 64, 2), "minecraft:air"); // a hole as well: it must wait for the tree
        SiteTasks.Result r = eval(w, Map.of(DIRT, 5));
        assertEquals(List.of(new Cell(-1, 65, 3), new Cell(-1, 66, 3), new Cell(-1, 67, 3), new Cell(-1, 68, 3)),
            r.trees().getFirst().logsBottomUp(w), "every log of the tree");
        assertEquals(1, r.trees().size());
        assertTrue(cells(r, BuildTask.Kind.BREAK).isEmpty(), "its feller's, and there is nothing else to do");
        assertTrue(cells(r, BuildTask.Kind.PLACE).isEmpty());
        assertFalse(r.audit().ready());
        // the low logs are gone: what hangs over the site still belongs to it
        SiteTasks s = site();
        s.evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(DIRT, 5), t -> false, 0);
        for (int y = 65; y <= 67; y++) w.set(new Cell(-1, y, 3), "minecraft:air");
        assertEquals(1, s.evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(DIRT, 5), t -> false, 0).trees().size());
    }

    @Test
    void aTreeSomebodyGaveUpIsWorkLogByLogLowestFirst() {
        SimWorld w = ground();
        for (int y = 65; y <= 68; y++) w.set(new Cell(-1, y, 3), LOG);
        SiteTasks.Result r = site().evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(), t -> true, 0);
        assertEquals(List.of(new Cell(-1, 65, 3), new Cell(-1, 66, 3), new Cell(-1, 67, 3), new Cell(-1, 68, 3)),
            cells(r, BuildTask.Kind.BREAK));
        assertEquals(1, r.trees().size(), "and still a tree for whoever did not try it");
    }

    @Test
    void groundAwayFromTheTreesIsCutWhileTheyStand() {
        SimWorld w = ground();
        for (int y = 65; y <= 68; y++) w.set(new Cell(-1, y, -1), LOG);
        w.set(new Cell(1, 65, 0), DIRT);
        w.set(new Cell(3, 65, 3), DIRT);
        assertEquals(List.of(new Cell(3, 65, 3)), cells(eval(w, Map.of()), BuildTask.Kind.BREAK), "a feller stands by the other");
        for (int y = 65; y <= 68; y++) w.set(new Cell(-1, y, -1), "minecraft:air");
        assertEquals(2, cells(eval(w, Map.of()), BuildTask.Kind.BREAK).size());
    }

    @Test
    void leavesGoLastAfterTheFills() {
        SimWorld w = ground();
        w.set(new Cell(0, 65, 3), LEAVES);
        w.set(new Cell(3, 64, 3), "minecraft:air");
        SiteTasks.Result r = eval(w, Map.of(DIRT, 5));
        assertEquals(List.of(new Cell(3, 64, 3)), cells(r, BuildTask.Kind.PLACE));
        assertTrue(cells(r, BuildTask.Kind.BREAK).isEmpty(), "the leaves wait for the fill");
        w.set(new Cell(3, 64, 3), DIRT);
        assertEquals(List.of(new Cell(0, 65, 3)), cells(eval(w, Map.of(DIRT, 4)), BuildTask.Kind.BREAK));
    }

    @Test
    void aLowLeafOverAFillColumnIsCutBeforeTheColumnIsFilled() {
        SimWorld w = ground();
        w.set(new Cell(3, 64, 3), "minecraft:air");
        w.set(new Cell(3, 65, 3), LEAVES); // roofs the hole, within two cells of the ground
        SiteTasks.Result r = eval(w, Map.of(DIRT, 5));
        assertEquals(List.of(new Cell(3, 65, 3)), cells(r, BuildTask.Kind.BREAK));
        assertTrue(cells(r, BuildTask.Kind.PLACE).isEmpty(), "the fill waits for the leaf");
    }

    @Test
    void aHighLeafOverAFillColumnWaitsForTheFill() {
        SimWorld w = ground();
        w.set(new Cell(3, 64, 3), "minecraft:air");
        w.set(new Cell(3, 64 + SiteTasks.LOW_LEAVES + 1, 3), LEAVES);
        SiteTasks.Result r = eval(w, Map.of(DIRT, 5));
        assertEquals(List.of(new Cell(3, 64, 3)), cells(r, BuildTask.Kind.PLACE));
        assertTrue(cells(r, BuildTask.Kind.BREAK).isEmpty(), "leaves out of the hole's way go last");
    }

    @Test
    void anUnknownCellGetsNoTaskAndIsReportedNotReady() {
        SimWorld w = SimWorld.sparse();
        for (int x = -1; x <= 3; x++) {
            for (int z = -1; z <= 3; z++) {
                for (int y = 55; y <= 65; y++) w.set(new Cell(x, y, z), y <= 64 ? STONE : "minecraft:air");
            }
        }
        w.unload(new Cell(3, 65, 3));
        SiteTasks.Result r = eval(w, Map.of(DIRT, 5));
        assertTrue(r.pool().tasks().isEmpty(), "nothing to go to: the cell is not loaded");
        assertEquals(1, r.audit().unknown());
        assertFalse(r.audit().ready());
    }

    @Test
    void aHoleIsFilledLowestCellFirst() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:air");
        w.set(new Cell(1, 63, 3), "minecraft:air");
        SiteTasks.Result r = eval(w, Map.of(DIRT, 5));
        assertEquals(List.of(new Cell(1, 63, 3)), cells(r, BuildTask.Kind.PLACE), "the cell above waits for its support");
        w.set(new Cell(1, 63, 3), DIRT);
        assertEquals(List.of(new Cell(1, 64, 3)), cells(eval(w, Map.of(DIRT, 4)), BuildTask.Kind.PLACE));
    }

    @Test
    void whatTheBodiesCarryGoesInBeforeAnythingIsFetched() {
        SimWorld w = ground();
        for (int x = -1; x <= 1; x++) for (int y = 63; y <= 64; y++) w.set(new Cell(x, y, 3), "minecraft:air");
        Map<String, Integer> stock = Map.of(DIRT, 2, "minecraft:cobblestone", 20);
        List<String> items = new ArrayList<>();
        for (BuildTask t : site().evaluate(w, Set.of(), Set.of(), Map.of(DIRT, 2), stock, t -> false, 0).pool().tasks()) items.add(t.item());
        assertEquals(List.of(DIRT, DIRT, "minecraft:cobblestone"), items, "two in hand, the third from the chest");
    }

    @Test
    void theRimOfAHoleIsFilledBeforeItsInside() {
        SimWorld w = ground();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) w.set(new Cell(x, 64, z), "minecraft:air");
        List<Cell> next = cells(eval(w, Map.of(DIRT, 20)), BuildTask.Kind.PLACE);
        assertEquals(8, next.size());
        assertFalse(next.contains(new Cell(0, 64, 0)), "the middle column waits for the ring around it");
    }

    @Test
    void pondPlantsAreWhackedBeforeAnyFill() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:seagrass");
        w.set(new Cell(2, 64, 3), "minecraft:air");
        SiteTasks.Result r = eval(w, Map.of(DIRT, 5));
        assertEquals(List.of(new Cell(1, 64, 3)), cells(r, BuildTask.Kind.BREAK));
        assertTrue(cells(r, BuildTask.Kind.PLACE).isEmpty());
    }

    /** Run 20261206T211308640465Z: an orange tulip in a ground-level hole was planned as fill and never broken. */
    @Test
    void aFlowerInAHoleIsPickedBeforeTheHoleIsFilled() {
        SimWorld w = ground();
        w.set(new Cell(-1, 64, 3), "minecraft:orange_tulip");
        w.set(new Cell(2, 64, 3), "minecraft:air");
        SiteTasks.Result r = eval(w, Map.of(DIRT, 5));
        assertEquals(List.of(new Cell(-1, 64, 3)), cells(r, BuildTask.Kind.BREAK), "no block goes into a flower's cell");
        assertTrue(cells(r, BuildTask.Kind.PLACE).isEmpty(), "fills wait until nothing is left to cut");
        w.set(new Cell(-1, 64, 3), "minecraft:air");
        assertEquals(List.of(new Cell(-1, 64, 3), new Cell(2, 64, 3)), cells(eval(w, Map.of(DIRT, 5)), BuildTask.Kind.PLACE));
    }

    @Test
    void sugarCaneInAHoleIsCutBeforeTheFill() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:sugar_cane[age=0]");
        assertEquals(List.of(new Cell(1, 64, 3)), cells(eval(w, Map.of(DIRT, 5)), BuildTask.Kind.BREAK));
    }

    @Test
    void grassAFernAndWaterInAHoleAreFilledOverNotCut() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:short_grass");
        w.set(new Cell(2, 64, 3), "minecraft:water[level=0]");
        w.set(new Cell(3, 64, 3), "minecraft:fern");
        SiteTasks.Result r = eval(w, Map.of(DIRT, 5));
        assertTrue(cells(r, BuildTask.Kind.BREAK).isEmpty(), "a placed block replaces them, as for a player");
        assertEquals(Set.of(new Cell(1, 64, 3), new Cell(2, 64, 3), new Cell(3, 64, 3)), Set.copyOf(cells(r, BuildTask.Kind.PLACE)));
    }

    @Test
    void withoutFillStockOneMoundOfHillDirtIsCut() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:air");
        w.set(new Cell(2, 64, 3), "minecraft:air");
        for (int x = 8; x <= 9; x++) w.set(new Cell(x, 65, 5), DIRT); // 5 cells beyond the site edge
        SiteTasks.Result r = eval(w, Map.of());
        assertEquals(List.of(new Cell(8, 65, 5), new Cell(9, 65, 5)), cells(r, BuildTask.Kind.BREAK));
        assertTrue(cells(r, BuildTask.Kind.PLACE).isEmpty(), "no dirt in hand: nothing to place yet");
    }

    @Test
    void hillDirtIsOnlyForWhatTheStockLacks() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:air");
        w.set(new Cell(2, 64, 3), "minecraft:air");
        w.set(new Cell(8, 65, 5), DIRT);
        w.set(new Cell(9, 65, 5), DIRT);
        SiteTasks.Result r = eval(w, Map.of(DIRT, 1));
        assertEquals(List.of(new Cell(8, 65, 5)), cells(r, BuildTask.Kind.BREAK), "one cell short, one cell cut");
        assertEquals(2, cells(r, BuildTask.Kind.PLACE).size());
        assertEquals(Map.of(DIRT, 2), r.need());
    }

    @Test
    void theHouseCobblestoneIsNeverSpentOnFill() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:air");
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(0, 65, 0), "minecraft:cobblestone");
        cells.put(new Cell(1, 65, 0), "minecraft:cobblestone");
        SiteTasks s = new SiteTasks(BuildRig.template(cells), 1, Set.of());
        SiteTasks.Result r = s.evaluate(w, Set.of(), Set.of(), Map.of(), Map.of("minecraft:cobblestone", 2), t -> false, 0);
        assertTrue(cells(r, BuildTask.Kind.PLACE).isEmpty(), "both cobblestones belong to the house");
    }

    @Test
    void theAuditReportsBlockedForACellNoOneMayEdit() {
        SimWorld w = ground();
        w.set(new Cell(3, 65, 3), "minecraft:chest[facing=north,type=single,waterlogged=false]");
        SiteTasks.Audit a = eval(w, Map.of()).audit();
        assertEquals(SiteTasks.Stop.BLOCKED, a.stop());
        assertEquals("protected", a.blocked().get(new Cell(3, 65, 3)));
    }

    @Test
    void aSetAsideCellKeepsTheSiteFromBeingReady() {
        SimWorld w = ground();
        w.set(new Cell(3, 65, 3), "minecraft:stone");
        SiteTasks.Result r = site().evaluate(w, Set.of(new Cell(3, 65, 3)), Set.of(), Map.of(), Map.of(), t -> false, 0);
        assertTrue(r.pool().tasks().isEmpty());
        assertEquals(SiteTasks.Stop.BLOCKED, r.audit().stop());
    }

    @Test
    void anUnloadedCellMakesTheAuditUnknown() {
        SimWorld w = SimWorld.sparse();
        for (int x = -1; x <= 3; x++) {
            for (int z = -1; z <= 3; z++) {
                for (int y = 55; y <= 65; y++) w.set(new Cell(x, y, z), y <= 64 ? STONE : "minecraft:air");
            }
        }
        w.unload(new Cell(3, 65, 3));
        assertEquals(SiteTasks.Stop.UNKNOWN, eval(w, Map.of()).audit().stop());
    }

    @Test
    void lyingFillerDropsSuppressHillDiggingAndTriggerCollection() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:air");
        w.set(new Cell(2, 64, 3), "minecraft:air");
        w.set(new Cell(8, 65, 5), DIRT);
        w.set(new Cell(9, 65, 5), DIRT);
        SiteTasks.Result r = site().evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(), Map.of(DIRT, 2), 1, true,
            t -> false, 0);
        assertTrue(cells(r, BuildTask.Kind.BREAK).isEmpty(), "2 lying dirt drops cover the 2 holes");
        assertFalse(r.borrowing());
        assertTrue(r.collectDrops());
    }

    @Test
    void partialLyingFillerDropsReduceHillDigging() {
        SimWorld w = ground();
        w.set(new Cell(0, 64, 3), "minecraft:air");
        w.set(new Cell(1, 64, 3), "minecraft:air");
        w.set(new Cell(2, 64, 3), "minecraft:air");
        w.set(new Cell(8, 65, 5), DIRT);
        w.set(new Cell(9, 65, 5), DIRT);
        w.set(new Cell(10, 65, 5), DIRT);
        SiteTasks.Result r = site().evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(), Map.of(DIRT, 2), 1, true,
            t -> false, 0);
        assertEquals(List.of(new Cell(8, 65, 5)), cells(r, BuildTask.Kind.BREAK));
        assertTrue(r.borrowing());
        assertFalse(r.collectDrops());
    }

    @Test
    void largeFillCountBorrowsOneBatchThenDoesNotReBorrowWhilePlacing() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 50, -12), new Cell(25, 64, 25)), STONE);
        Map<Cell, String> bigHouse = new LinkedHashMap<>();
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) bigHouse.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SiteTasks big = new SiteTasks(BuildRig.template(bigHouse), 1, Set.of());
        List<Cell> holes = new ArrayList<>();
        for (int x = 0; x <= 7 && holes.size() < 70; x++) {
            for (int z = -1; z <= 8 && holes.size() < 70; z++) {
                Cell h = new Cell(x, 64, z);
                w.set(h, "minecraft:air");
                holes.add(h);
            }
        }
        for (int x = 11; x <= 15; x++) {
            for (int z = 0; z <= 6; z++) {
                w.set(new Cell(x, 65, z), DIRT);
                w.set(new Cell(x, 66, z), DIRT);
            }
        }
        SiteTasks.Result r1 = big.evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(), Map.of(), 1, true, t -> false, 0);
        assertTrue(r1.borrowing());
        assertEquals(SiteRules.BORROW_MAX, cells(r1, BuildTask.Kind.BREAK).size());

        SiteTasks.Result r2 = big.evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(),
            Map.of(DIRT, SiteRules.BORROW_MAX), 1, true, t -> false, 1);
        assertFalse(r2.borrowing());
        assertTrue(r2.collectDrops());
        assertTrue(cells(r2, BuildTask.Kind.BREAK).isEmpty());

        SiteTasks.Result r3 = big.evaluate(w, Set.of(), Set.of(), Map.of(DIRT, 10), Map.of(DIRT, 10),
            Map.of(), 1, false, t -> false, 2);
        assertFalse(r3.borrowing(), "holding filler never triggers a new borrow batch");
        assertFalse(r3.collectDrops());
        assertTrue(cells(r3, BuildTask.Kind.BREAK).isEmpty());

        for (int i = 0; i < 64; i++) w.set(holes.get(i), DIRT);
        SiteTasks.Result r4 = big.evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(), Map.of(), 1, true, t -> false, 3);
        assertTrue(r4.borrowing());
        assertEquals(6, cells(r4, BuildTask.Kind.BREAK).size());
    }

    @Test
    void deferredOrEmptyHillClearsBorrowing() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:air");
        w.set(new Cell(2, 64, 3), "minecraft:air");
        w.set(new Cell(8, 65, 5), DIRT);
        SiteTasks.Result r = site().evaluate(w, Set.of(new Cell(8, 65, 5)), Set.of(), Map.of(), Map.of(), Map.of(),
            1, true, t -> false, 0);
        assertTrue(cells(r, BuildTask.Kind.BREAK).isEmpty());
        assertFalse(r.borrowing());
        assertFalse(r.collectDrops());
    }

    static final String COBBLE = "minecraft:cobblestone";

    private static SimWorld twoHoles() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:air");
        w.set(new Cell(2, 64, 3), "minecraft:air");
        return w;
    }

    @Test
    void chestCobblestoneFillsThePondWhenNothingIsReservedForCrafting() {
        SiteTasks.Result r = site().evaluate(twoHoles(), Set.of(), Set.of(), Map.of(), Map.of(COBBLE, 2), Map.of(), 1, false,
            Map.of(), t -> false, 0);
        assertEquals(2, cells(r, BuildTask.Kind.PLACE).size());
        assertEquals(Map.of(COBBLE, 2), r.need());
    }

    @Test
    void cobblestoneReservedForCraftingIsNotChestFiller() {
        SiteTasks.Result r = site().evaluate(twoHoles(), Set.of(), Set.of(), Map.of(), Map.of(COBBLE, 2), Map.of(), 1, true,
            Map.of(COBBLE, 2), t -> false, 0);
        assertTrue(cells(r, BuildTask.Kind.PLACE).isEmpty(), "the furnaces' cobblestone stays in the chest");
        assertTrue(r.need().isEmpty());
    }

    @Test
    void onlyTheCobblestoneBeyondTheReserveCountsTowardTheFill() {
        SimWorld w = twoHoles();
        w.set(new Cell(8, 65, 5), DIRT);
        w.set(new Cell(9, 65, 5), DIRT);
        SiteTasks.Result free = site().evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(COBBLE, 3), Map.of(), 1, true,
            Map.of(), t -> false, 0);
        assertFalse(free.borrowing(), "three cobblestones cover the two holes");
        SiteTasks.Result kept = site().evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(COBBLE, 3), Map.of(), 1, true,
            Map.of(COBBLE, 2), t -> false, 0);
        assertTrue(kept.borrowing(), "one is left once two are kept: the hill's dirt makes up the rest");
        assertEquals(1, cells(kept, BuildTask.Kind.BREAK).size());
    }

    @Test
    void reservedCobblestoneLyingOnTheSiteIsNotCollectedAsFiller() {
        SimWorld w = twoHoles();
        w.set(new Cell(8, 65, 5), DIRT);
        SiteTasks.Result r = site().evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(), Map.of(COBBLE, 2), 1, true,
            Map.of(COBBLE, 2), t -> false, 0);
        assertFalse(r.collectDrops(), "it is the furnaces', not the pond's");
        assertTrue(r.borrowing(), "the pond falls back on the hill's dirt");
    }

    @Test
    void cobblestoneInHandIsAlsoHeldBackWhenTheCrewNeedsItToCraft() {
        SiteTasks.Result r = site().evaluate(twoHoles(), Set.of(), Set.of(), Map.of(COBBLE, 2), Map.of(COBBLE, 2), Map.of(), 1,
            false, Map.of(COBBLE, 2), t -> false, 0);
        assertTrue(cells(r, BuildTask.Kind.PLACE).isEmpty());
    }

    @Test
    void houseCobblestoneDropsAloneDoNotCountAsSiteFiller() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 1), "minecraft:air");
        w.set(new Cell(8, 65, 5), DIRT);
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(0, 65, 0), "minecraft:cobblestone");
        cells.put(new Cell(1, 65, 0), "minecraft:cobblestone");
        SiteTasks s = new SiteTasks(BuildRig.template(cells), 1, Set.of());
        SiteTasks.Result r = s.evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(),
            Map.of("minecraft:cobblestone", 2), 1, true, t -> false, 0);
        assertEquals(List.of(new Cell(8, 65, 5)), cells(r, BuildTask.Kind.BREAK));
        assertTrue(r.borrowing());
        assertFalse(r.collectDrops());
    }
}
