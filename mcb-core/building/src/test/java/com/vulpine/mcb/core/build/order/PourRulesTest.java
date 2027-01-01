package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.BuildTask;
import com.vulpine.mcb.core.build.order.PourCell.Status;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** When water and lava are poured, on hand-made basins over a stone floor at y=0. */
class PourRulesTest {
    static final String COBBLE = "minecraft:cobblestone";
    static final String STONE = "minecraft:stone";
    static final String WATER = "minecraft:water[level=0]";
    static final String LAVA = "minecraft:lava[level=0]";
    static final String BUCKET = "minecraft:bucket", WATER_BUCKET = "minecraft:water_bucket", LAVA_BUCKET = "minecraft:lava_bucket";
    static final String STAIR = "minecraft:stone_stairs[facing=north,half=bottom,shape=straight,waterlogged=%s]";

    final MemoryWorld world = new MemoryWorld();
    final LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
    final Map<String, Integer> stock = new HashMap<>(Map.of(COBBLE, 64, "minecraft:stone_stairs", 8, WATER_BUCKET, 64));

    PourRulesTest() {
        world.fill(new Box(new Cell(-6, 0, -6), new Cell(20, 0, 20)), STONE);
    }

    /** A walled basin, {@code wide} by {@code deep} cells inside from (1, y, 1), with fluid in it. */
    void basin(int wide, int deep, int low, int high, String fluid) {
        for (int y = low; y <= high; y++) {
            for (int x = 0; x <= wide + 1; x++) {
                for (int z = 0; z <= deep + 1; z++) {
                    boolean wall = x == 0 || z == 0 || x == wide + 1 || z == deep + 1;
                    cells.put(new Cell(x, y, z), wall ? COBBLE : fluid);
                }
            }
        }
    }

    void buildAll(String state) {
        cells.forEach((c, s) -> {
            if (s.equals(state)) world.set(c, s);
        });
    }

    Plan plan(Set<Cell> deferred) {
        Template t = Template.of("t", new Cell(0, 1, 0), new Cell(16, 4, 16), cells);
        BuildBoard board = new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1));
        return new PlaceRules(board).plan(Stock.of(stock), deferred, Set.of());
    }

    Plan plan() {
        return plan(Set.of());
    }

    static Status status(Plan p, Cell c) {
        return p.pours().stream().filter(x -> x.cell().equals(c)).findFirst().orElseThrow().status();
    }

    static Set<Cell> ready(Plan p) {
        return p.pours().stream().filter(x -> x.status() == Status.READY).map(PourCell::cell).collect(Collectors.toSet());
    }

    static List<BuildTask> uses(Plan p) {
        return BuildOrder.pool(p).tasks().stream().filter(t -> t.kind() == BuildTask.Kind.USE).toList();
    }

    @Test
    void aBasinIsPouredOnceItsWallsStand() {
        basin(2, 1, 1, 1, WATER);
        Plan before = plan();
        assertEquals(Status.WALLS, status(before, new Cell(1, 1, 1)));
        assertFalse(before.finished());
        assertTrue(uses(before).isEmpty());

        buildAll(COBBLE);
        Plan p = plan();
        assertEquals(Set.of(new Cell(1, 1, 1), new Cell(2, 1, 1)), ready(p));
        assertFalse(p.finished());
        BuildTask task = uses(p).getFirst();
        assertEquals(WATER_BUCKET, task.item());
        assertEquals(Map.of(WATER_BUCKET, 1), task.cost());

        buildAll(WATER);
        assertTrue(plan().finished());
    }

    @Test
    void aWallGivenUpDoesNotKeepTheBasinDry() {
        basin(2, 1, 1, 1, WATER);
        buildAll(COBBLE);
        world.set(new Cell(0, 1, 1), "minecraft:air");
        assertEquals(Set.of(), ready(plan()));
        assertEquals(2, ready(plan(Set.of(new Cell(0, 1, 1)))).size());
    }

    /**
     * On a wide site there is time for a wall nobody gets to just now. The base's channel was poured over two hoppers that were set aside: it ran out
     * there, washed the redstone under it away, and two bots put that back for an hour (live, January 1).
     */
    @Test
    void onAWideSiteAWallThatIsSetAsideIsWaitedForWhileThereIsOtherWork() {
        basin(2, 2, 1, 1, WATER);
        buildAll(COBBLE);
        Cell wall = new Cell(0, 1, 1), far = new Cell(80, 1, 80);
        world.set(wall, "minecraft:air");
        world.fill(new Box(new Cell(80, 0, 80), new Cell(80, 0, 80)), STONE);
        cells.put(far, COBBLE);
        Template t = Template.of("t", new Cell(0, 1, 0), new Cell(90, 4, 90), cells);
        BuildBoard board = new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1));
        assertEquals(Set.of(), ready(new PlaceRules(board).plan(Stock.of(stock), Set.of(wall), Set.of())));
        world.set(far, COBBLE);
        board = new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1));
        assertFalse(ready(new PlaceRules(board).plan(Stock.of(stock), Set.of(wall), Set.of())).isEmpty(), "nothing else is left");
    }

    @Test
    void theLowestLayerIsPouredFirst() {
        basin(2, 1, 1, 2, WATER);
        buildAll(COBBLE);
        Plan p = plan();
        assertEquals(Status.READY, status(p, new Cell(1, 1, 1)));
        assertEquals(Status.LOWER, status(p, new Cell(1, 2, 1)));
        world.set(new Cell(1, 1, 1), WATER);
        world.set(new Cell(2, 1, 1), WATER);
        assertEquals(Set.of(new Cell(1, 2, 1), new Cell(2, 2, 1)), ready(plan()));
        // a cell set aside does not hold the layer over it
        world.set(new Cell(2, 1, 1), "minecraft:air");
        assertEquals(Status.DEFERRED, status(plan(Set.of(new Cell(2, 1, 1))), new Cell(2, 1, 1)));
        assertEquals(Status.READY, status(plan(Set.of(new Cell(2, 1, 1))), new Cell(1, 2, 1)));
    }

    @Test
    void aCellBetweenTwoSourcesFillsByItself() {
        basin(3, 1, 1, 1, WATER);
        buildAll(COBBLE);
        world.set(new Cell(1, 1, 1), WATER);
        world.set(new Cell(3, 1, 1), WATER);
        Plan p = plan();
        assertEquals(Status.FILLS, status(p, new Cell(2, 1, 1)));
        assertFalse(p.finished());
        assertNull(p.shortfall().get(WATER_BUCKET));
    }

    @Test
    void whatDoesNotFillIsPoured() {
        basin(3, 1, 1, 1, WATER);
        buildAll(COBBLE);
        world.set(new Cell(1, 1, 1), WATER);
        world.set(new Cell(3, 1, 1), WATER);
        Template t = Template.of("t", new Cell(0, 1, 0), new Cell(16, 4, 16), cells);
        BuildBoard board = new BuildBoard(t, Facts.vanilla(), world, BuildBoard.watchBox(t, 1));
        PlaceRules rules = new PlaceRules(board);
        Cell middle = new Cell(2, 1, 1);
        assertEquals(Status.FILLS, status(rules.plan(Stock.of(stock), Set.of(), Set.of()), middle));
        rules.pourAnyway(Set.of(middle));
        assertEquals(Set.of(middle), ready(rules.plan(Stock.of(stock), Set.of(), Set.of())));
    }

    @Test
    void emptyBucketsAreNotKeptWhereNoneCanBeFilled() {
        basin(2, 1, 1, 1, WATER);
        stock.put(BUCKET, 3);
        assertNull(plan().remaining().get(BUCKET));
    }

    @Test
    void lavaNeverFillsByItself() {
        basin(3, 1, 1, 1, LAVA);
        buildAll(COBBLE);
        stock.put(LAVA_BUCKET, 1);
        world.set(new Cell(1, 1, 1), LAVA);
        world.set(new Cell(3, 1, 1), LAVA);
        Plan p = plan();
        assertEquals(Status.READY, status(p, new Cell(2, 1, 1)));
        assertEquals(LAVA_BUCKET, uses(p).getFirst().item());
    }

    @Test
    void everyLavaCellIsBilled() {
        basin(3, 1, 1, 1, LAVA);
        assertEquals(3, plan().remaining().get(LAVA_BUCKET));
        assertEquals(3, plan().shortfall().get(LAVA_BUCKET));
    }

    @Test
    void aStairIsWateredAfterItIsPlaced() {
        Cell c = new Cell(3, 1, 3);
        cells.put(c, STAIR.formatted("true"));
        Plan before = plan();
        assertTrue(before.pours().isEmpty());
        assertEquals(1, before.remaining().get(WATER_BUCKET));
        world.set(c, STAIR.formatted("false"));
        assertEquals(Set.of(c), ready(plan()));
        world.set(c, STAIR.formatted("true"));
        assertTrue(plan().finished());
    }

    @Test
    void twoBucketsMakeASourceThatNeverRunsOut() {
        basin(4, 4, 1, 1, WATER);
        buildAll(COBBLE);
        stock.put(WATER_BUCKET, 2);
        Plan p = plan();
        assertEquals(2, p.remaining().get(WATER_BUCKET));
        assertNull(p.shortfall().get(WATER_BUCKET));
        assertEquals(2, ready(p).size());
        assertEquals(14, p.pours().stream().filter(x -> x.status() == Status.SOURCE_FIRST).count());

        ready(p).forEach(c -> world.set(c, WATER));
        stock.remove(WATER_BUCKET);
        stock.put(BUCKET, 2);
        p = plan();
        assertNull(p.shortfall().get(WATER_BUCKET));
        Cell middle = p.pours().stream().filter(x -> x.status() == Status.FILLS).findFirst().orElseThrow().cell();
        assertTrue(uses(p).isEmpty());
        assertEquals(2, p.remaining().get(BUCKET)); // the empties are the build's: nobody puts them away

        world.set(middle, WATER);
        p = plan();
        assertEquals(2, p.remaining().get(BUCKET));
        assertEquals(List.of(middle), p.scoops());
        assertNull(p.shortfall().get(WATER_BUCKET));
        assertTrue(ready(p).isEmpty()); // no full bucket yet
        List<BuildTask> scoops = uses(p);
        assertEquals(1, scoops.size());
        assertEquals(middle, scoops.getFirst().cell());
        assertEquals(BUCKET, scoops.getFirst().item());

        stock.put(WATER_BUCKET, 1);
        stock.put(BUCKET, 1);
        p = plan();
        assertFalse(ready(p).isEmpty());
    }

    @Test
    void cellsOutOfReachForNowDoNotRaiseTheBill() {
        basin(3, 3, 1, 1, WATER);
        buildAll(COBBLE);
        stock.put(WATER_BUCKET, 2);
        Set<Cell> all = cells.keySet().stream().filter(c -> cells.get(c).equals(WATER)).collect(Collectors.toSet());
        Plan p = plan(all);
        assertEquals(2, p.remaining().get(WATER_BUCKET));
        assertEquals(Map.of(), p.shortfall());

        // the only two buckets are kept for the source, not spent on a cell that leads to none
        all.remove(new Cell(3, 1, 3));
        assertEquals(Set.of(), ready(plan(all)));
    }

    @Test
    void enoughBucketsPourTheWholeLayerAtOnce() {
        basin(4, 4, 1, 1, WATER);
        buildAll(COBBLE);
        assertEquals(16, ready(plan()).size());
    }

    @Test
    void withoutASpotForASourceEveryCellIsBilled() {
        basin(2, 1, 1, 2, WATER);
        assertEquals(4, plan().remaining().get(WATER_BUCKET));
    }

    @Test
    void theNeedIsTheWaterWhenOnlyPoursAreLeft() {
        basin(2, 1, 1, 1, WATER);
        buildAll(COBBLE);
        stock.remove(WATER_BUCKET);
        Plan p = plan();
        assertEquals(Status.NO_BUCKET, status(p, new Cell(1, 1, 1)));
        assertEquals(2, BuildOrder.pool(p).needs().get(WATER_BUCKET));
    }

    @Test
    void aBlockGoesOverTheWaterTheTemplateWants() {
        basin(2, 1, 1, 1, WATER);
        cells.put(new Cell(1, 2, 1), COBBLE);
        cells.put(new Cell(0, 2, 1), COBBLE);
        buildAll(COBBLE);
        world.set(new Cell(1, 2, 1), "minecraft:air");
        buildAll(WATER);
        Plan p = plan();
        assertNull(p.place(new Cell(1, 2, 1)).gate());
        assertEquals(PlaceStatus.READY, p.place(new Cell(1, 2, 1)).status());
    }

    @Test
    void aPlantIsPlantedInItsWater() {
        Cell c = new Cell(3, 1, 3);
        world.set(new Cell(3, 0, 3), "minecraft:dirt");
        cells.put(c, "minecraft:seagrass");
        stock.put("minecraft:seagrass", 1);
        Plan p = plan();
        assertEquals(Set.of(c), ready(p));
        assertEquals(1, p.remaining().get("minecraft:seagrass"));
        world.set(c, WATER);
        p = plan();
        assertTrue(p.pours().isEmpty());
        assertEquals(PlaceStatus.READY, p.place(c).status());
    }

    /** Garden fixture, three bodies: the second bucket went beside the first, where no cell touches both, and that was the last one. */
    @Test
    void theLastBucketFinishesTheSourceThatIsHalfMade() {
        basin(3, 3, 1, 1, WATER);
        buildAll(COBBLE);
        world.set(new Cell(1, 1, 2), WATER);
        stock.put(WATER_BUCKET, 1);
        stock.put(BUCKET, 1);
        // the cell that would have made the pair is out of reach for now
        assertEquals(Set.of(new Cell(2, 1, 3)), ready(plan(Set.of(new Cell(2, 1, 1)))));
    }
}
