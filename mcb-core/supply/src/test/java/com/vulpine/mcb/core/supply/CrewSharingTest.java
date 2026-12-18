package com.vulpine.mcb.core.supply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Two jobs of one crew on one {@link CrewStock}: what one learns or reserves the other knows at once. */
class CrewSharingTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String LOG = "minecraft:oak_log";
    private static final Cell A = new Cell(0, 64, 0);
    private static final Cell B = new Cell(5, 64, 0);
    private static final Cell FAR = new Cell(200, 64, 0);
    private static final ItemFacts FACTS = ItemFacts.of(Map.of(), Map.of());

    private MemoryWorld world;
    private CrewStock stock;
    private SupplyLedger one;
    private SupplyLedger two;

    private static Map<String, Integer> map(Object... kv) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return m;
    }

    private static ScriptedBody body(String id, Object... kv) {
        return new ScriptedBody(id).inventory(new Inventory(map(kv), 30));
    }

    private SupplyLedger ledger(String job) {
        return new SupplyLedger(job, new ClaimTable(), stock, FACTS, new RecipeBook(), (c, f, t) -> Optional.empty());
    }

    @BeforeEach
    void setUp() {
        world = new MemoryWorld().set(A, "minecraft:chest").set(B, "minecraft:barrel").set(FAR, "minecraft:chest");
        stock = new CrewStock(world);
        one = ledger("one");
        two = ledger("two");
    }

    @Test
    void bothJobsShareTheStockAndItsWorld() {
        assertSame(stock, one.stock());
        assertSame(world, one.world());
        assertSame(world, new SupplyLedger("j", new ClaimTable(), world, FACTS, new RecipeBook(),
            (c, f, t) -> Optional.empty()).stock().world());
    }

    @Test
    void aWithdrawalSeenByOneJobIsKnownToTheOtherAtOnce() {
        one.observe(A, map(PLANKS, 64), 1, "ann");
        assertEquals(64, two.available(A, PLANKS, "bob", 1));
        one.observe(A, map(PLANKS, 10), 2, "ann");
        assertEquals(10, two.available(A, PLANKS, "bob", 2));
        assertEquals("ann", two.container(A).orElseThrow().seenBy());
        two.forget(A);
        assertTrue(one.container(A).isEmpty());
    }

    @Test
    void aReservationOfOneJobIsSeenByTheOther() {
        one.observe(A, map(PLANKS, 64), 1, "ann");
        one.track(body("ann"));
        one.reserve("ann", A, map(PLANKS, 60), 1);
        assertEquals(4, two.available(A, PLANKS, "bob", 2));
        assertEquals(1, two.reservations(2).size());
        one.untrack("ann");
        assertEquals(64, two.available(A, PLANKS, "bob", 2));
    }

    @Test
    void anotherJobsReservationDoesNotCutThisJobsShareOfItsOwnNeed() {
        one.track(body("ann"));
        two.track(body("bob"));
        two.reserve("bob", A, map(PLANKS, 30), 0);
        one.setNeed(map(PLANKS, 40));
        assertEquals(map(PLANKS, 40), one.share("ann", map(PLANKS, 64), 0));
        one.track(body("cid"));
        one.reserve("cid", A, map(PLANKS, 30), 0);
        assertEquals(map(PLANKS, 10), one.share("ann", map(PLANKS, 64), 0));
    }

    @Test
    void scopeNarrowsWhatTheJobReadsButNotWhatItWrites() {
        one.scope(c -> c.x() < 100);
        one.observe(FAR, map(LOG, 5), 1, "ann");
        one.observe(A, map(PLANKS, 3), 1, "ann");
        assertTrue(one.container(FAR).isEmpty());
        assertEquals(List.of(A), one.containers().stream().map(CrewStock.Container::cell).toList());
        assertEquals(map(PLANKS, 3), one.stored());
        assertEquals(0, one.available(FAR, LOG, "ann", 1));
        assertEquals(5, two.available(FAR, LOG, "bob", 1));
    }

    @Test
    void readingTheScopedContainersLooksOnlyAtTheOnesNearIt() {
        MemoryWorld many = new MemoryWorld();
        int[] reads = {0};
        CrewStock big = new CrewStock(c -> {
            reads[0]++;
            return many.state(c);
        });
        for (int i = 0; i < 300; i++) {
            Cell c = new Cell(10 * i, 64, 40);
            many.set(c, "minecraft:chest");
            big.observe(c, map(PLANKS, 1), 1, "a");
        }
        SupplyLedger job = new SupplyLedger("job", new ClaimTable(), big, FACTS, new RecipeBook(),
            (c, f, t) -> Optional.empty());
        job.scope(c -> c.x() < 100);
        many.set(new Cell(0, 64, 40), "minecraft:air");

        reads[0] = 0;
        assertEquals(9, job.containers().size(), "the broken one is gone, the rest of the first ten stay");
        assertTrue(reads[0] < 60, reads[0] + " world reads for ten containers in scope");
        assertEquals(299, big.containers().size(), "what is out of scope is still the crew's");
    }

    @Test
    void aDoubleChestGrownFromTwoSinglesIsInScopeByItsKeptHalf() {
        Cell west = new Cell(10, 64, 40);
        Cell east = new Cell(11, 64, 40);
        world.set(west, "minecraft:chest").set(east, "minecraft:chest");
        one.scope(c -> c.x() <= 10);
        one.observe(west, map(PLANKS, 3), 1, "ann");
        one.observe(east, map(PLANKS, 4), 2, "ann");
        world.set(west, "minecraft:chest[facing=north,type=left]").set(east, "minecraft:chest[facing=north,type=right]");
        assertEquals(List.of(west), one.containers().stream().map(CrewStock.Container::cell).toList());
        assertEquals(map(PLANKS, 7), one.stored());
        two.scope(c -> c.x() > 10);
        assertTrue(two.containers().isEmpty(), "the kept half decides, not the cell the record was made at");
    }

    @Test
    void theContainersVersionMovesWithTheCellsTheJobMayReadOnly() {
        long v = one.containersVersion();
        one.observe(A, map(PLANKS, 3), 1, "ann");
        assertTrue(one.containersVersion() > v, "the crew learned of a chest");
        v = one.containersVersion();
        one.observe(A, map(PLANKS, 1), 2, "ann");
        assertEquals(v, one.containersVersion());
        one.addContainer(FAR);
        assertTrue(one.containersVersion() > v);
        v = one.containersVersion();
        one.addContainer(FAR);
        assertEquals(v, one.containersVersion(), "told of it twice");
        one.scope(c -> false);
        assertTrue(one.containersVersion() > v, "a new scope");
    }

    @Test
    void aContainerTheJobWasToldOfIsAlwaysInScope() {
        one.scope(c -> false);
        one.addContainer(FAR);
        stock.observe(FAR, map(LOG, 5), 1, "bob");
        stock.observe(A, map(LOG, 5), 1, "bob");
        assertEquals(List.of(FAR), one.containers().stream().map(CrewStock.Container::cell).toList());
        assertEquals(5, one.available(FAR, LOG, "ann", 1));
    }

    @Test
    void doubtShowsTheContainerUnopenedToThisJobOnlyAndALookEndsIt() {
        one.observe(A, map(PLANKS, 20), 1, "ann");
        one.doubt(A);
        var doubted = one.container(A).orElseThrow();
        assertFalse(doubted.known());
        assertTrue(doubted.contents().isEmpty());
        assertEquals(0, one.available(A, PLANKS, "ann", 2));
        assertTrue(one.stored().isEmpty());
        // the crew's memory is untouched
        assertEquals(20, two.available(A, PLANKS, "bob", 2));
        assertEquals(1, stock.container(A).orElseThrow().seenTick());
        // another bot's look, through any job or none, ends the doubt
        stock.observe(A, map(PLANKS, 18), 3, "bob");
        assertEquals(18, one.available(A, PLANKS, "ann", 3));
        assertTrue(one.container(A).orElseThrow().known());
        one.doubt(new Cell(50, 64, 50));
        assertTrue(one.container(new Cell(50, 64, 50)).isEmpty());
    }

    @Test
    void aTablePlacedByOneJobServesTheOtherWithinItsScope() {
        Cell table = new Cell(3, 64, 3);
        Cell farTable = new Cell(150, 64, 3);
        world.set(table, "minecraft:crafting_table").set(farTable, "minecraft:crafting_table");
        one.noteStation(Station.CRAFTING_TABLE, table);
        assertEquals(Optional.of(table), two.station(Station.CRAFTING_TABLE));
        assertEquals(Optional.of(table), stock.stations().placed(Station.CRAFTING_TABLE, c -> true));

        two.scope(c -> c.x() > 100);
        assertTrue(two.station(Station.CRAFTING_TABLE).isEmpty(), "out of the job's scope");
        two.noteStation(Station.CRAFTING_TABLE, farTable);
        assertEquals(Optional.of(farTable), two.station(Station.CRAFTING_TABLE));
        assertEquals(Optional.of(table), one.station(Station.CRAFTING_TABLE), "the one noted first comes first");

        world.set(table, "minecraft:air");
        assertEquals(Optional.of(farTable), one.station(Station.CRAFTING_TABLE), "a broken table is forgotten crew-wide");
        assertEquals(List.of(farTable), stock.stations().cells(c -> true));
    }

    @Test
    void aTableBeingPlacedByAnotherJobsBodyIsWaitedForWhileItsClaimLives() {
        ClaimTable shared = new ClaimTable();
        SupplyLedger a = new SupplyLedger("a", shared, stock, FACTS, new RecipeBook(), (c, f, t) -> Optional.empty());
        SupplyLedger b = new SupplyLedger("b", shared, stock, FACTS, new RecipeBook(), (c, f, t) -> Optional.empty());
        Cell spot = new Cell(4, 64, 4);
        shared.claim(ClaimKey.station(spot), "ann", 0, 20);
        a.markPlacing(Station.CRAFTING_TABLE, spot);
        assertEquals(Optional.of(spot), b.placing(Station.CRAFTING_TABLE, "bob", 1));
        assertTrue(a.placing(Station.CRAFTING_TABLE, "ann", 1).isEmpty(), "not waiting on itself");
        b.scope(c -> c.x() > 100);
        assertTrue(b.placing(Station.CRAFTING_TABLE, "bob", 1).isEmpty(), "out of scope");
        assertEquals(Optional.of(spot), a.placing(Station.CRAFTING_TABLE, "bob", 1));
        assertTrue(a.placing(Station.CRAFTING_TABLE, "bob", 30).isEmpty(), "the claim lapsed");
        assertTrue(a.placing(Station.CRAFTING_TABLE, "bob", 1).isEmpty(), "and the pending spot went with it");

        shared.claim(ClaimKey.station(spot), "ann", 40, 20);
        a.markPlacing(Station.CRAFTING_TABLE, spot);
        b.clearPlacing(Station.CRAFTING_TABLE, spot);
        assertTrue(a.placing(Station.CRAFTING_TABLE, "bob", 41).isEmpty());
    }

    @Test
    void eachJobSeesTheCrewsFurnacesInItsScopeAndWorksOnlyItsOwnBatches() {
        Cell near = new Cell(2, 64, 6);
        Cell far = new Cell(150, 64, 6);
        world.set(near, "minecraft:furnace").set(far, "minecraft:furnace");
        ClaimTable shared = new ClaimTable();
        SupplyLedger build = new SupplyLedger("b1", shared, stock, FACTS, new RecipeBook(), (c, f, t) -> Optional.empty());
        SupplyLedger errand = new SupplyLedger("b1", shared, stock, FACTS, new RecipeBook(), (c, f, t) -> Optional.empty());
        build.scope(c -> c.x() < 100);
        Furnaces mine = build.furnaces();
        assertSame(mine, build.furnaces());
        assertEquals("b1", mine.owner());
        Furnaces gather = errand.furnaces("gather:b1");
        assertEquals("gather:b1", gather.owner());
        mine.note(near);
        gather.note(far);
        assertEquals(List.of(near), mine.cells(), "the far one is out of the build's scope");
        assertEquals(List.of(near, far), gather.cells());

        var recipe = com.vulpine.mcb.core.item.RecipeTable.vanilla().get("minecraft:iron_ingot_from_smelting_raw_iron");
        var batch = gather.open(near, recipe, "minecraft:coal", "ann", 0);
        batch.count = 6;
        assertEquals(Map.of("minecraft:iron_ingot", 6), mine.pendingOutput());
        assertTrue(mine.free(near, 1).isEmpty(), "the errand's batch cooks there");
        assertEquals(Optional.of(near), mine.any(1));
        assertTrue(mine.batches().isEmpty());
        assertEquals(List.of(batch), gather.batches());
        gather.releaseAll();
        assertTrue(stock.furnaces().batches(null, c -> true).isEmpty());
        assertEquals(Optional.of(near), mine.free(near, 2));
    }

    @Test
    void stockSeenByAnotherJobClearsThisJobsShortfall() {
        one.reportShortfall(map(PLANKS, 5, LOG, 1), 1);
        two.observe(A, map(PLANKS, 2), 2, "bob");
        assertEquals(map(LOG, 1), one.shortfall());
        assertEquals(map(LOG, 1), one.snapshot(2).get("shortfall"));
        assertTrue(one.reportShortfall(map(PLANKS, 3), 3));
    }
}
