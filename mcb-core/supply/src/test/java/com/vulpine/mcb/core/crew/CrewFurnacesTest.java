package com.vulpine.mcb.core.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.RecipeTable;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The crew's furnaces and what cooks in them, shared by every job of the crew; each batch is one job's. */
class CrewFurnacesTest {
    private static final String FURNACE = "minecraft:furnace";
    private static final Cell A = new Cell(0, 64, 0);
    private static final Cell B = new Cell(4, 64, 0);
    private static final Cell FAR = new Cell(200, 64, 0);
    private static final Predicate<Cell> ALL = c -> true;
    private static final Predicate<Cell> HOME = c -> c.x() < 100;
    private static final Recipe IRON = RecipeTable.vanilla().get("minecraft:iron_ingot_from_smelting_raw_iron");
    private static final Recipe STONE = RecipeTable.vanilla().get("minecraft:stone");

    private MemoryWorld world;
    private ClaimTable claims;
    private CrewFurnaces furnaces;

    @BeforeEach
    void setUp() {
        world = new MemoryWorld().set(A, FURNACE).set(B, FURNACE).set(FAR, FURNACE);
        claims = new ClaimTable();
        CrewStock stock = new CrewStock(world);
        furnaces = stock.furnaces();
        assertSame(furnaces, stock.furnaces(), "one book per crew");
        furnaces.note(A);
        furnaces.note(B);
        furnaces.note(FAR);
    }

    @Test
    void aBatchIsTheOpeningJobsAndKeepsItsFurnaceClaimed() {
        Batch batch = furnaces.open(A, "build", IRON, "minecraft:coal", "ann", claims, 0);
        assertEquals("build", batch.owner());
        assertEquals("minecraft:raw_iron", batch.ingredient);
        assertEquals("minecraft:iron_ingot", batch.result);
        assertEquals("minecraft:coal", batch.fuel);
        assertEquals(IRON.id(), batch.recipeId);
        assertTrue(batch.busy);
        assertFalse(batch.cooking());
        assertTrue(claims.heldByOther(CrewFurnaces.key(A), "gather", 1));
        assertEquals(Optional.of("build"), claims.owner(CrewFurnaces.key(A), 1));

        furnaces.tick("build", claims, HOME, 90);
        assertEquals(Optional.of("build"), claims.owner(CrewFurnaces.key(A), 150), "renewed by its owner's tick");
        furnaces.tick("gather", claims, HOME, 180);
        assertTrue(claims.owner(CrewFurnaces.key(A), 191).isEmpty(), "another job's tick does not keep it");
        furnaces.close(A);
        assertTrue(furnaces.batch(A).isEmpty());
    }

    @Test
    void freeSkipsWhatCooksWhatAnotherHoldsAndWhatIsOutOfScope() {
        assertEquals(Optional.of(A), furnaces.free(A, HOME, claims, "build", 0));
        furnaces.open(A, "gather:build", IRON, "minecraft:coal", null, claims, 0);
        assertEquals(Optional.of(B), furnaces.free(A, HOME, claims, "build", 0));
        claims.claim(CrewFurnaces.key(B), "stranger", 0);
        assertTrue(furnaces.free(A, HOME, claims, "build", 1).isEmpty());
        assertEquals(Optional.of(FAR), furnaces.free(A, ALL, claims, "build", 1));
        assertEquals(Optional.of(A), furnaces.any(HOME, 1), "a furnace that works, busy or not");
        assertEquals(List.of(A, B), furnaces.cells(HOME));
    }

    @Test
    void aFurnaceHoldingSomeoneElsesWorkIsLeftAloneForAWhile() {
        furnaces.open(A, "build", IRON, "minecraft:coal", null, claims, 0);
        furnaces.occupied(A, 10);
        assertTrue(furnaces.batch(A).isEmpty());
        assertTrue(claims.owner(CrewFurnaces.key(A), 11).isEmpty());
        assertEquals(Optional.of(B), furnaces.any(HOME, 11));
        assertEquals(Optional.of(B), furnaces.free(A, HOME, claims, "build", 11));
        assertEquals(Optional.of(A), furnaces.free(A, HOME, claims, "build", 10 + CrewFurnaces.OCCUPIED_TICKS));
        furnaces.occupied(B, 10);
        furnaces.occupied(A, 10);
        assertTrue(furnaces.any(HOME, 11).isEmpty());
    }

    @Test
    void aBrokenFurnaceTakesItsBatchWithItAndAnUnloadedOneStays() {
        Batch batch = furnaces.open(B, "build", IRON, "minecraft:coal", null, claims, 0);
        world.set(B, "minecraft:air");
        furnaces.tick("other", claims, c -> c.x() > 100, 1);
        assertTrue(furnaces.batch(B).isPresent(), "out of the ticking job's scope");
        furnaces.tick("other", claims, HOME, 1);
        assertTrue(furnaces.batch(B).isEmpty());
        assertTrue(claims.owner(CrewFurnaces.key(B), 2).isEmpty());
        assertEquals(List.of(A), furnaces.cells(HOME));
        assertFalse(batch.cooking());

        CrewFurnaces blind = new CrewStock(null).furnaces();
        blind.note(A);
        blind.tick("x", claims, ALL, 1);
        assertEquals(List.of(A), blind.cells(ALL), "no world: nothing is pruned");
        MemoryWorld unloaded = new MemoryWorld().unload(FAR);
        CrewFurnaces dark = new CrewStock(unloaded).furnaces();
        dark.note(FAR);
        dark.tick("x", claims, ALL, 1);
        assertEquals(List.of(FAR), dark.cells(ALL), "unloaded: kept");
    }

    @Test
    void pendingOutputCountsEveryBatchInScopeUntilCollected() {
        Batch iron = furnaces.open(A, "build", IRON, "minecraft:coal", null, claims, 0);
        iron.count = 11;
        Batch stone = furnaces.open(B, "gather:build", STONE, "minecraft:coal", "ann", claims, 0);
        stone.count = 5;
        Batch far = furnaces.open(FAR, "build", IRON, "minecraft:coal", null, claims, 0);
        far.count = 7;
        assertEquals(Map.of("minecraft:iron_ingot", 11, "minecraft:stone", 5), furnaces.pendingOutput(HOME));
        assertEquals(Map.of("minecraft:iron_ingot", 18, "minecraft:stone", 5), furnaces.pendingOutput(ALL));
        furnaces.close(A);
        assertEquals(Map.of("minecraft:stone", 5), furnaces.pendingOutput(HOME));
    }

    @Test
    void readyCookingAndUnemptiedAreAskedOfOneJobsBatchesOrAnyones() {
        Batch mine = furnaces.open(A, "build", IRON, "minecraft:coal", "ann", claims, 0);
        Batch theirs = furnaces.open(B, "gather:build", STONE, "minecraft:coal", "bob", claims, 0);
        assertTrue(furnaces.ready("build", null, HOME, 0).isEmpty(), "busy: being loaded");
        mine.count = 2;
        mine.readyTick = 400;
        mine.busy = false;
        theirs.count = 1;
        theirs.readyTick = 200;
        theirs.busy = false;
        assertEquals(Optional.of(theirs), furnaces.cooking(null, HOME, 0));
        assertEquals(Optional.of(mine), furnaces.cooking("build", HOME, 0));
        assertTrue(furnaces.ready("build", null, HOME, 300).isEmpty());
        assertEquals(Optional.of(theirs), furnaces.ready(null, null, HOME, 300));
        assertEquals(Optional.of(theirs), furnaces.ready(null, "bob", HOME, 300));
        assertTrue(furnaces.ready(null, "ann", HOME, 300).isEmpty());
        assertEquals(Optional.of(mine), furnaces.ready("build", "ann", HOME, 400));
        mine.retryTick = 500;
        assertEquals(500, mine.due());
        assertTrue(furnaces.ready("build", "ann", HOME, 450).isEmpty());
        assertEquals(Optional.of(mine), furnaces.unemptied("build", HOME, 450));
        assertTrue(furnaces.unemptied("build", HOME, 500).isEmpty());
        assertTrue(furnaces.cooking("build", HOME, 450).isEmpty());
        assertEquals(List.of(mine), furnaces.batches("build", HOME));
        assertEquals(List.of(mine, theirs), furnaces.batches(null, HOME));
        assertEquals(2, mine.output());
    }

    @Test
    void keepersLeaveAndAreReplacedWithinOneJobsBatches() {
        Batch mine = furnaces.open(A, "build", IRON, "minecraft:coal", "ann", claims, 0);
        Batch theirs = furnaces.open(B, "gather:build", IRON, "minecraft:coal", "ann", claims, 0);
        furnaces.left("build", "ann");
        assertNull(mine.keeper);
        assertEquals("ann", theirs.keeper, "another job's batch keeps its keeper");
        furnaces.adopt("build", "cid", HOME);
        assertEquals("cid", mine.keeper);
        assertEquals("ann", theirs.keeper);
    }

    @Test
    void anErrandReleasingItsBatchesNeverTouchesTheEnclosingBuilds() {
        Batch build = furnaces.open(A, "build", IRON, "minecraft:coal", null, claims, 0);
        furnaces.open(B, "gather:build", STONE, "minecraft:coal", null, claims, 0);
        furnaces.releaseOwnedBy("gather:build");
        assertTrue(furnaces.batch(B).isEmpty());
        assertTrue(claims.owner(CrewFurnaces.key(B), 1).isEmpty());
        assertSame(build, furnaces.batch(A).orElseThrow());
        assertEquals(Optional.of("build"), claims.owner(CrewFurnaces.key(A), 1));
        furnaces.releaseOwnedBy("build");
        assertTrue(furnaces.batches(null, ALL).isEmpty());
    }

    @Test
    void aPhaseThatEndsHandsItsBatchesToTheNextJobOfTheCrew() {
        Batch cooking = furnaces.open(A, "until_structure", IRON, "minecraft:coal", "ann", claims, 0);
        cooking.count = 4;
        cooking.readyTick = 800;
        cooking.busy = false;
        furnaces.orphanOwnedBy("until_structure");
        assertNull(cooking.owner());
        assertTrue(claims.owner(CrewFurnaces.key(A), 1).isEmpty());
        assertEquals(Map.of("minecraft:iron_ingot", 4), furnaces.pendingOutput(HOME), "still cooking for the crew");

        ClaimTable next = new ClaimTable();
        assertTrue(furnaces.inherit("details", next, c -> c.x() > 100, 10).isEmpty(), "out of scope");
        assertEquals(List.of(cooking), furnaces.inherit("details", next, HOME, 10));
        assertEquals("details", cooking.owner());
        assertEquals(Optional.of("details"), next.owner(CrewFurnaces.key(A), 11));
        assertEquals(Optional.of(cooking), furnaces.ready("details", null, HOME, 800));
        assertTrue(furnaces.inherit("third", next, HOME, 12).isEmpty(), "a live owner keeps it");
    }

    @Test
    void aBatchWhoseOwnerStoppedTickingIsInheritedOnceItsClaimLapses() {
        Batch lost = furnaces.open(A, "crashed", IRON, "minecraft:coal", null, claims, 0);
        assertTrue(furnaces.inherit("next", claims, HOME, 50).isEmpty());
        assertEquals(List.of(lost), furnaces.inherit("next", claims, HOME, 200));
        assertEquals("next", lost.owner());
    }

    @Test
    void theSnapshotListsTheBatchesInScope() {
        Batch batch = furnaces.open(A, "build", IRON, "minecraft:coal", "ann", claims, 0);
        batch.count = 3;
        furnaces.open(FAR, "build", IRON, "minecraft:coal", null, claims, 0);
        assertEquals(List.of(Map.of("cell", A.text(), "job", "build", "owner", "ann", "item", "minecraft:iron_ingot",
            "count", 3, "ready_tick", 0L)), furnaces.snapshot(HOME));
        batch.readyTick = 600;
        assertEquals(600L, furnaces.snapshot(HOME).getFirst().get("ready_tick"));
        furnaces.orphanOwnedBy("build");
        assertEquals("", furnaces.snapshot(HOME).getFirst().get("job"));
    }
}
