package com.vulpine.mcb.core.supply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.crew.CrewFurnaces;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.RecipeTable;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** One job's view of the crew's furnaces: its scope, its claims, its own batches. */
class FurnacesTest {
    private static final Cell A = new Cell(0, 64, 0);
    private static final Cell B = new Cell(3, 64, 0);
    private static final Recipe IRON = RecipeTable.vanilla().get("minecraft:iron_ingot_from_smelting_raw_iron");

    private MemoryWorld world;
    private CrewStock stock;
    private ClaimTable claims;

    private SupplyLedger ledger(String job) {
        return new SupplyLedger(job, claims, stock, ItemFacts.vanilla(), RecipeBook.vanilla(), (c, f, t) -> Optional.empty());
    }

    @BeforeEach
    void setUp() {
        world = new MemoryWorld().set(A, "minecraft:furnace").set(B, "minecraft:furnace");
        stock = new CrewStock(world);
        claims = new ClaimTable();
    }

    @Test
    void aBatchIsLoadedCookedAndCollectedThroughTheJobsView() {
        Furnaces f = ledger("build").furnaces();
        f.note(A);
        f.note(B);
        assertEquals(Optional.of(A), f.free(A, 0));
        var batch = f.open(A, IRON, "minecraft:coal", "ann", 0);
        assertTrue(f.ready("ann", 0).isEmpty());
        batch.count = 3;
        batch.readyTick = 600;
        batch.busy = false;
        assertEquals(Optional.of(batch), f.cooking(10));
        assertEquals(Optional.of(batch), f.ready("ann", 600));
        assertEquals(Optional.of(batch), f.ready(null, 600));
        batch.retryTick = 700;
        assertEquals(Optional.of(batch), f.unemptied(650));
        f.tick(90);
        assertEquals(Optional.of("build"), claims.owner(CrewFurnaces.key(A), 150));
        f.left("ann");
        assertNull(batch.keeper);
        f.adopt("bob");
        assertEquals("bob", batch.keeper);
        assertEquals(1, f.snapshot().size());
        f.occupied(B, 0);
        assertTrue(f.any(0).isPresent());
        f.close(A);
        assertTrue(f.batches().isEmpty());
    }

    @Test
    void aPhaseHandsItsBatchesOverAndTheNextOneInheritsThem() {
        Furnaces first = ledger("until_structure").furnaces();
        first.note(A);
        var batch = first.open(A, IRON, "minecraft:coal", "ann", 0);
        batch.count = 2;
        batch.readyTick = 400;
        batch.busy = false;
        first.handOver();
        assertTrue(first.batches().isEmpty());
        Furnaces details = ledger("details").furnaces();
        assertEquals(Map.of("minecraft:iron_ingot", 2), details.pendingOutput());
        assertEquals(List.of(batch), details.inherit(5));
        assertEquals(List.of(batch), details.batches());
        assertEquals(Optional.of("details"), claims.owner(CrewFurnaces.key(A), 6));
    }
}
