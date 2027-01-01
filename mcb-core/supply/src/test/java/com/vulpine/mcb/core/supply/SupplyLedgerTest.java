package com.vulpine.mcb.core.supply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.crew.CrewStock.Reservation;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SupplyLedgerTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String LOG = "minecraft:oak_log";
    private static final String TABLE = ItemIds.CRAFTING_TABLE;
    private static final Cell A = new Cell(0, 64, 0);
    private static final Cell B = new Cell(5, 64, 0);
    private static final ItemFacts FACTS = ItemFacts.of(Map.of(), Map.of("minecraft:bread", 5));

    private MemoryWorld world;
    private RecipeBook book;
    private SupplyLedger ledger;
    private ClaimTable claims;

    private static Map<String, Integer> map(Object... kv) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return m;
    }

    /** What a body saw in the container: every container result is someone's look. */
    private void see(Cell c, Map<String, Integer> contents, long tick) {
        ledger.observe(c, contents, tick, "seer");
    }

    private static ScriptedBody body(String id, Object... kv) {
        return new ScriptedBody(id).inventory(new Inventory(map(kv), 30));
    }

    @BeforeEach
    void setUp() {
        world = new MemoryWorld();
        world.set(A, "minecraft:chest").set(B, "minecraft:barrel");
        book = new RecipeBook()
            .add(new Recipe("planks", List.of(Recipe.Ingredient.of(LOG, 1)), PLANKS, 4, Recipe.Station.INVENTORY))
            .add(new Recipe("table", List.of(Recipe.Ingredient.of(PLANKS, 4)), TABLE, 1, Recipe.Station.INVENTORY))
            .add(new Recipe("stick_block", List.of(Recipe.Ingredient.of(PLANKS, 2)), "minecraft:stick", 4,
                Recipe.Station.CRAFTING_TABLE));
        claims = new ClaimTable();
        ledger = new SupplyLedger("job", claims, world, FACTS, book, (c, f, t) -> Optional.empty());
    }

    /** The base has 400 boxes, and its job added up what is in them dozens of times a tick (live, December 31). */
    @Test
    void whatTheChestsHoldIsReadInTheWorldOnceATick() {
        int[] reads = {0};
        WorldView counted = c -> {
            reads[0]++;
            return world.state(c);
        };
        ledger = new SupplyLedger("job", claims, counted, FACTS, book, (c, f, t) -> Optional.empty());
        see(A, map(PLANKS, 3), 0);
        see(B, map(PLANKS, 4), 0);
        ledger.newTick();
        assertEquals(map(PLANKS, 7), ledger.stored());
        int once = reads[0];
        assertEquals(map(PLANKS, 7), ledger.stored());
        assertEquals(once, reads[0]);
        see(A, map(PLANKS, 1), 1);
        assertEquals(map(PLANKS, 5), ledger.stored(), "what a body sees counts at once");
        ledger.doubt(B);
        assertEquals(map(PLANKS, 1), ledger.stored(), "and what it doubts");
        world.set(A, "minecraft:air");
        ledger.newTick();
        assertEquals(Map.of(), ledger.stored(), "a broken one is missed on the next tick");
    }

    @Test
    void containerCellsAreEveryBlockOfTheContainersInScope() {
        Cell left = new Cell(10, 64, 0), right = new Cell(11, 64, 0), far = new Cell(40, 64, 0);
        world.set(left, "minecraft:chest[facing=north,type=left]").set(right, "minecraft:chest[facing=north,type=right]");
        see(left, map(PLANKS, 1), 0);
        see(far, map(PLANKS, 1), 0);
        ledger.addContainer(A);
        ledger.scope(c -> c.x() < 20);
        assertEquals(java.util.Set.of(A, left, right), ledger.containerCells());
        var blind = new SupplyLedger("j", new ClaimTable(), (WorldView) null, FACTS, book, (c, f, t) -> Optional.empty());
        blind.addContainer(A);
        assertEquals(java.util.Set.of(A), blind.containerCells());
    }

    // ---- constructor and accessors ----

    @Test
    void accessorsReturnWhatWasGiven() {
        assertEquals("job", ledger.jobId());
        assertNotNull(ledger.claims());
        assertEquals(world, ledger.world());
        assertEquals(FACTS, ledger.facts());
        assertEquals(book, ledger.recipes());
        assertNotNull(ledger.spots());
    }

    // ---- containers ----

    @Test
    void addContainerIsKnownButUnseenAndNoOpWhenRepeated() {
        ledger.addContainer(A);
        var c = ledger.container(A).orElseThrow();
        assertEquals(-1, c.seenTick());
        assertFalse(c.known());
        assertTrue(c.contents().isEmpty());
        see(A, map(PLANKS, 10), 5);
        ledger.addContainer(A);
        assertEquals(10, ledger.container(A).orElseThrow().contents().get(PLANKS));
        assertTrue(ledger.container(A).orElseThrow().known());
    }

    @Test
    void observeReplacesContentsDropsZerosAndAddsNewCells() {
        see(A, map(PLANKS, 10, LOG, 0, "minecraft:coal", -2), 7);
        var c = ledger.container(A).orElseThrow();
        assertEquals(map(PLANKS, 10), c.contents());
        assertEquals(7, c.seenTick());
        see(A, map(LOG, 3), 9);
        assertEquals(map(LOG, 3), ledger.container(A).orElseThrow().contents());
        assertEquals(9, ledger.container(A).orElseThrow().seenTick());
    }

    @Test
    void containersAreSortedAndStoredSums() {
        see(B, map(PLANKS, 4, LOG, 1), 1);
        see(A, map(PLANKS, 6), 2);
        assertEquals(List.of(A, B), ledger.containers().stream().map(CrewStock.Container::cell).toList());
        assertEquals(map(LOG, 1, PLANKS, 10), ledger.stored());
    }

    @Test
    void forgetRemovesAndUnknownCellIsEmpty() {
        see(A, map(PLANKS, 1), 1);
        ledger.forget(A);
        assertTrue(ledger.container(A).isEmpty());
        assertEquals(0, ledger.available(A, PLANKS, "x", 0));
    }

    @Test
    void brokenContainerIsForgottenOnRead() {
        see(A, map(PLANKS, 50), 1);
        see(B, map(PLANKS, 5), 1);
        world.set(A, "minecraft:air");
        assertEquals(map(PLANKS, 5), ledger.stored());
        assertTrue(ledger.container(A).isEmpty());
        world.set(B, "minecraft:stone");
        assertTrue(ledger.containers().isEmpty());
        assertEquals(0, ledger.available(B, PLANKS, "x", 0));
    }

    @Test
    void containerKindsAndUnloadedCellsAreKept() {
        Cell trapped = new Cell(1, 64, 0);
        Cell shulker = new Cell(2, 64, 0);
        Cell unloaded = new Cell(3, 64, 0);
        world.set(trapped, "minecraft:trapped_chest").set(shulker, "minecraft:blue_shulker_box").set(unloaded, "minecraft:chest");
        for (Cell c : List.of(trapped, shulker, unloaded)) ledger.addContainer(c);
        world.unload(unloaded);
        assertEquals(3, ledger.containers().size());
    }

    @Test
    void nullWorldSkipsVerification() {
        var blind = new SupplyLedger("j", new ClaimTable(), (WorldView) null, FACTS, book, (c, f, t) -> Optional.empty());
        blind.observe(A, map(PLANKS, 3), 1, "x");
        assertEquals(map(PLANKS, 3), blind.stored());
        blind.noteStation(Recipe.Station.CRAFTING_TABLE, A);
        assertEquals(Optional.of(A), blind.station(Recipe.Station.CRAFTING_TABLE));
    }

    // ---- bodies ----

    @Test
    void trackedBodiesReadLiveInventory() {
        var a = body("a", PLANKS, 5);
        ledger.track(a);
        ledger.track(body("b"));
        assertEquals(List.of("a", "b"), List.copyOf(ledger.bodies()));
        assertEquals(5, ledger.carried("a").count(PLANKS));
        a.inventory(new Inventory(map(PLANKS, 9), 30));
        assertEquals(9, ledger.carried("a").count(PLANKS));
        assertThrows(IllegalArgumentException.class, () -> ledger.carried("zzz"));
    }

    @Test
    void untrackReleasesReservations() {
        ledger.track(body("a"));
        ledger.reserve("a", A, map(PLANKS, 5), 0);
        ledger.untrack("a");
        assertTrue(ledger.bodies().isEmpty());
        assertTrue(ledger.reservations(0).isEmpty());
    }

    // ---- reservations ----

    @Test
    void secondBodySeesNothingOfTheLastStack() {
        see(A, map(PLANKS, 64), 0);
        ledger.reserve("a", A, map(PLANKS, 64), 0);
        assertEquals(0, ledger.available(A, PLANKS, "b", 1));
        assertEquals(64, ledger.available(A, PLANKS, "a", 1));
    }

    @Test
    void expiryFreesTheStackAndRenewExtendsIt() {
        see(A, map(PLANKS, 64), 0);
        ledger.reserve("a", A, map(PLANKS, 64), 100);
        assertEquals(0, ledger.available(A, PLANKS, "b", 100 + CrewStock.RESERVE_TTL - 1));
        assertEquals(64, ledger.available(A, PLANKS, "b", 100 + CrewStock.RESERVE_TTL));
        ledger.renew("a", 500);
        assertEquals(0, ledger.available(A, PLANKS, "b", 500 + CrewStock.RESERVE_TTL - 1));
        assertEquals(64, ledger.available(A, PLANKS, "b", 500 + CrewStock.RESERVE_TTL));
    }

    @Test
    void reserveReplacesThatBodysReservationsAtTheCell() {
        see(A, map(PLANKS, 64, LOG, 10), 0);
        ledger.reserve("a", A, map(PLANKS, 30), 0);
        ledger.reserve("a", A, map(LOG, 4, PLANKS, 0), 0);
        assertEquals(64, ledger.available(A, PLANKS, "b", 1));
        assertEquals(6, ledger.available(A, LOG, "b", 1));
    }

    @Test
    void availableNeverGoesNegative() {
        see(A, map(PLANKS, 10), 0);
        ledger.reserve("a", A, map(PLANKS, 8), 0);
        ledger.reserve("b", A, map(PLANKS, 8), 0);
        assertEquals(0, ledger.available(A, PLANKS, "c", 1));
    }

    @Test
    void releaseAndReleaseAll() {
        ledger.reserve("a", A, map(PLANKS, 1), 0);
        ledger.reserve("a", B, map(PLANKS, 1), 0);
        ledger.reserve("b", B, map(PLANKS, 1), 0);
        ledger.release("a", A);
        assertEquals(2, ledger.reservations(0).size());
        ledger.releaseAll("a");
        assertEquals(List.of("b"), ledger.reservations(0).stream().map(Reservation::body).toList());
    }

    @Test
    void reservationsAreLiveOnlyAndSorted() {
        ledger.reserve("b", A, map(PLANKS, 1), 0);
        ledger.reserve("a", B, map(PLANKS, 1, LOG, 2), 0);
        ledger.reserve("a", A, map(PLANKS, 3), 0);
        ledger.reserve("old", A, map(PLANKS, 3), -CrewStock.RESERVE_TTL - 5);
        var live = ledger.reservations(0);
        assertEquals(List.of("a", "a", "a", "b"), live.stream().map(Reservation::body).toList());
        assertEquals(List.of(A, B, B, A), live.stream().map(Reservation::cell).toList());
        assertEquals(List.of(LOG, PLANKS), live.subList(1, 3).stream().map(Reservation::item).toList());
        assertEquals(CrewStock.RESERVE_TTL, live.get(0).expires());
    }

    // ---- need and share ----

    @Test
    void setNeedKeepsOrderDropsNonPositiveAndReturnsCopy() {
        ledger.setNeed(map("z", 3, "a", 0, "m", 2));
        assertEquals(List.of("z", "m"), List.copyOf(ledger.need().keySet()));
        assertThrows(UnsupportedOperationException.class, () -> ledger.need().put("q", 1));
        ledger.setNeed(map());
        assertTrue(ledger.need().isEmpty());
    }

    @Test
    void shareCapsAcrossThreeBodies() {
        var a = body("a", PLANKS, 200);
        ledger.track(a);
        ledger.track(body("b"));
        ledger.track(body("c"));
        ledger.setNeed(map(PLANKS, 287));
        assertEquals(map(PLANKS, 87), ledger.share("b", map(PLANKS, 287), 0));
        ledger.reserve("c", A, map(PLANKS, 30), 0);
        assertEquals(map(PLANKS, 57), ledger.share("b", map(PLANKS, 287), 0));
        // c's own reservation does not count against c
        assertEquals(map(PLANKS, 87), ledger.share("c", map(PLANKS, 287), 0));
        // expired reservation counts no more
        assertEquals(map(PLANKS, 87), ledger.share("b", map(PLANKS, 287), CrewStock.RESERVE_TTL));
    }

    @Test
    void shareNeverCutsBelowWhatTheBodyHoldsAndKeepsOrder() {
        ledger.track(body("a", PLANKS, 100));
        ledger.track(body("b", PLANKS, 250));
        ledger.setNeed(map(PLANKS, 287));
        // cap for b = 287 - 100 = 187 but b holds 250 and wants 260: stays at its holding
        assertEquals(map(PLANKS, 250), ledger.share("b", map(PLANKS, 260), 0));
        assertEquals(map(PLANKS, 10), ledger.share("b", map(PLANKS, 10), 0));
    }

    @Test
    void shareLeavesOtherItemsAlone_dropsZeros_andToleratesUnknownBody() {
        ledger.track(body("a"));
        ledger.setNeed(map(PLANKS, 5));
        var out = ledger.share("a", map("minecraft:torch", 99, LOG, 0, PLANKS, 9), 0);
        assertEquals(map("minecraft:torch", 99, PLANKS, 5), out);
        assertEquals(List.of("minecraft:torch", PLANKS), List.copyOf(out.keySet()));
        assertEquals(map(PLANKS, 5), ledger.share("ghost", map(PLANKS, 9), 0));
    }

    @Test
    void shareDropsAnItemWhenOthersCoverTheNeed() {
        ledger.track(body("a", PLANKS, 50));
        ledger.track(body("b"));
        ledger.setNeed(map(PLANKS, 40));
        assertTrue(ledger.share("b", map(PLANKS, 10), 0).isEmpty());
    }

    // ---- cannotGet ----

    @Test
    void cannotGetIsEmptyWhenCarriedAndStockCover() {
        ledger.track(body("a", PLANKS, 10));
        see(A, map(PLANKS, 20), 0);
        assertTrue(ledger.cannotGet("a", map(PLANKS, 30), 0).isEmpty());
    }

    @Test
    void cannotGetIgnoresStockReservedByOthers() {
        ledger.track(body("a"));
        see(A, map(PLANKS, 20), 0);
        ledger.reserve("b", A, map(PLANKS, 20), 0);
        assertEquals(map(PLANKS, 5), ledger.cannotGet("a", map(PLANKS, 5), 0));
        assertTrue(ledger.cannotGet("a", map(PLANKS, 5), CrewStock.RESERVE_TTL).isEmpty());
    }

    @Test
    void cannotGetCraftsFromRawStock() {
        ledger.track(body("a"));
        see(A, map(LOG, 3), 0);
        assertTrue(ledger.cannotGet("a", map(PLANKS, 8), 0).isEmpty());
        // 3 logs make 12 planks: 13 is one short
        assertEquals(map(PLANKS, 1), ledger.cannotGet("a", map(PLANKS, 13), 0));
    }

    @Test
    void cannotGetReportsMissingInNeedOrder() {
        ledger.track(body("a"));
        var missing = ledger.cannotGet("a", map("minecraft:zzz", 2, "minecraft:aaa", 1), 0);
        assertEquals(List.of("minecraft:zzz", "minecraft:aaa"), List.copyOf(missing.keySet()));
    }

    @Test
    void cannotGetNeedsATableForTableRecipesUnlessOneStands() {
        ledger.track(body("a"));
        see(A, map(PLANKS, 2), 0);
        // sticks need a table, which needs 4 planks: 2 planks cannot cover both
        assertEquals(map("minecraft:stick", 4), ledger.cannotGet("a", map("minecraft:stick", 4), 0));
        // with a standing table it works
        world.set(new Cell(9, 64, 9), TABLE);
        ledger.noteStation(Recipe.Station.CRAFTING_TABLE, new Cell(9, 64, 9));
        assertTrue(ledger.cannotGet("a", map("minecraft:stick", 4), 0).isEmpty());
    }

    @Test
    void cannotGetCountsATableTheBodyAlreadyCarries() {
        ledger.track(body("a", TABLE, 1));
        see(A, map(PLANKS, 2), 0);
        assertTrue(ledger.cannotGet("a", map("minecraft:stick", 4), 0).isEmpty());
    }

    @Test
    void cannotGetBuildsTheTableWhenPlanksAreEnough() {
        ledger.track(body("a"));
        see(A, map(PLANKS, 6), 0);
        assertTrue(ledger.cannotGet("a", map("minecraft:stick", 4), 0).isEmpty());
    }

    @Test
    void cannotGetNeverUsesWhatTheJobStillHasToPlace() {
        ledger.track(body("a"));
        see(A, map(PLANKS, 10), 0);
        ledger.setNeed(map(PLANKS, 10));
        assertEquals(map("minecraft:stick", 4), ledger.cannotGet("a", map("minecraft:stick", 4), 0));
        // 12 planks: 2 are spare, enough for sticks but not for the table they need as well
        see(A, map(PLANKS, 12), 0);
        assertEquals(map("minecraft:stick", 4), ledger.cannotGet("a", map("minecraft:stick", 4), 0));
        ledger.setNeed(map(PLANKS, 2));
        assertTrue(ledger.cannotGet("a", map("minecraft:stick", 4), 0).isEmpty());
        // the wanted item itself is still had up to the count
        ledger.setNeed(map(PLANKS, 12));
        assertTrue(ledger.cannotGet("a", map(PLANKS, 12), 0).isEmpty());
    }

    @Test
    void cannotGetCountsATableAnotherBodyIsAlreadyPlacing() {
        ledger.track(body("a"));
        see(A, map(PLANKS, 2), 0);
        claims.claim(ClaimKey.station(B), "b", 0, 50);
        ledger.markPlacing(Recipe.Station.CRAFTING_TABLE, B);
        assertTrue(ledger.cannotGet("a", map("minecraft:stick", 4), 0).isEmpty());
        assertEquals(map("minecraft:stick", 4), ledger.cannotGet("a", map("minecraft:stick", 4), 50));
    }

    @Test
    void unobtainableLeavesNeededStockAloneAndHonoursTheCraftingFlag() {
        ledger.track(body("a"));
        see(A, map(LOG, 1), 0);
        assertTrue(ledger.unobtainable("a", map(PLANKS, 4), 0, true).isEmpty());
        assertEquals(map(PLANKS, 4), ledger.unobtainable("a", map(PLANKS, 4), 0, false));
        ledger.setNeed(map(LOG, 1));
        assertEquals(map(PLANKS, 4), ledger.unobtainable("a", map(PLANKS, 4), 0, true));
        assertEquals(map("minecraft:stick", 4), ledger.unobtainable("a", map("minecraft:stick", 4), 0, true));
    }

    // ---- shortfall ----

    @Test
    void shortfallListenerFiresOncePerNewItem() {
        List<Map<String, Integer>> heard = new ArrayList<>();
        ledger.onShortfall(m -> heard.add(new LinkedHashMap<>(m)));
        assertTrue(ledger.reportShortfall(map(PLANKS, 5, LOG, 0), 1));
        assertFalse(ledger.reportShortfall(map(PLANKS, 7), 2));
        assertEquals(1, heard.size());
        assertEquals(map(PLANKS, 5), heard.get(0));
        assertEquals(map(PLANKS, 7), ledger.shortfall());
        assertTrue(ledger.reportShortfall(map(PLANKS, 7, LOG, 2), 3));
        assertEquals(map(LOG, 2), heard.get(1));
        assertFalse(ledger.reportShortfall(map(), 4));
    }

    @Test
    void observingStockClearsOnlyThoseShortfallItemsSoTheyReportAgain() {
        List<Map<String, Integer>> heard = new ArrayList<>();
        ledger.onShortfall(m -> heard.add(new LinkedHashMap<>(m)));
        ledger.reportShortfall(map(PLANKS, 5, LOG, 2), 1);
        see(A, map(PLANKS, 1), 2);
        assertEquals(map(LOG, 2), ledger.shortfall());
        assertTrue(ledger.reportShortfall(map(PLANKS, 4), 3));
        assertEquals(2, heard.size());
        assertThrows(NullPointerException.class, () -> ledger.onShortfall(null));
    }

    @Test
    void clearingNeedDropsResolvedItemsFromShortfallWhileKeepingUnbuiltIngredients() {
        ledger.setNeed(map("minecraft:glass_pane", 2, "minecraft:lantern", 1));
        ledger.reportShortfall(map("minecraft:glass_pane", 1, "minecraft:stick", 4), 1);
        ledger.setNeed(map("minecraft:lantern", 1));
        assertEquals(map("minecraft:stick", 4), ledger.shortfall());
        ledger.setNeed(map());
        assertTrue(ledger.shortfall().isEmpty(), String.valueOf(ledger.shortfall()));

        // A ledger whose need was never set keeps shortfall entries even after setNeed(empty).
        SupplyLedger standalone = new SupplyLedger("standalone", claims, world, ItemFacts.vanilla(), RecipeBook.vanilla(),
            (c, f, t) -> Optional.empty());
        standalone.reportShortfall(map(PLANKS, 3), 1);
        standalone.setNeed(map());
        assertEquals(map(PLANKS, 3), standalone.shortfall());
    }

    // ---- stations ----

    @Test
    void stationsAreVerifiedLive() {
        Cell spot = new Cell(4, 64, 4);
        assertTrue(ledger.station(Recipe.Station.CRAFTING_TABLE).isEmpty());
        world.set(spot, TABLE);
        ledger.noteStation(Recipe.Station.CRAFTING_TABLE, spot);
        assertEquals(Optional.of(spot), ledger.station(Recipe.Station.CRAFTING_TABLE));
        world.unload(spot);
        assertEquals(Optional.of(spot), ledger.station(Recipe.Station.CRAFTING_TABLE));
        world.set(spot, "minecraft:air");
        assertTrue(ledger.station(Recipe.Station.CRAFTING_TABLE).isEmpty());
        // dropped for good, not just hidden
        world.set(spot, TABLE);
        assertTrue(ledger.station(Recipe.Station.CRAFTING_TABLE).isEmpty());
    }

    @Test
    void aPlacementIsPendingOnlyWhileTheSpotClaimIsLiveAndAnotherBodyHoldsIt() {
        var kind = Recipe.Station.CRAFTING_TABLE;
        Cell spot = new Cell(4, 64, 4);
        assertTrue(ledger.placing(kind, "a", 0).isEmpty());
        claims.claim(ClaimKey.station(spot), "b", 0, 20);
        ledger.markPlacing(kind, spot);
        assertEquals(Optional.of(spot), ledger.placing(kind, "a", 19));
        assertTrue(ledger.placing(kind, "b", 19).isEmpty());
        assertTrue(ledger.placing(kind, "a", 20).isEmpty());
        // expired for good: a new claim by someone else does not revive it
        claims.claim(ClaimKey.station(spot), "c", 25, 20);
        assertTrue(ledger.placing(kind, "a", 26).isEmpty());
    }

    @Test
    void clearingOrNotingAStationEndsThePending() {
        var kind = Recipe.Station.CRAFTING_TABLE;
        Cell spot = new Cell(4, 64, 4);
        claims.claim(ClaimKey.station(spot), "b", 0, 20);
        ledger.markPlacing(kind, spot);
        ledger.clearPlacing(kind, new Cell(9, 64, 9));
        assertTrue(ledger.placing(kind, "a", 1).isPresent());
        ledger.clearPlacing(kind, spot);
        assertTrue(ledger.placing(kind, "a", 1).isEmpty());
        ledger.markPlacing(kind, spot);
        world.set(spot, TABLE);
        ledger.noteStation(kind, spot);
        assertTrue(ledger.placing(kind, "a", 1).isEmpty());
    }

    @Test
    void protectDefaultsToNothingAndTakesAPredicate() {
        assertFalse(ledger.isProtected(A));
        ledger.protect(c -> c.x() == 0);
        assertTrue(ledger.isProtected(A));
        assertFalse(ledger.isProtected(B));
    }

    // ---- topups, fetch, stow ----

    @Test
    void foodTopupIsACarryTargetFromTheStores() {
        var a = body("a", "minecraft:bread", 6, ItemIds.SCAFFOLDING, 10);
        see(A, map("minecraft:bread", 50, ItemIds.SCAFFOLDING, 500), 0);
        assertEquals(map("minecraft:bread", 16), ledger.foodTopup(a));
        ledger.forget(A);
        assertTrue(ledger.foodTopup(body("b")).isEmpty());
    }

    @Test
    void fetchAndStowTrackTheBody() {
        var a = body("a");
        assertNotNull(ledger.fetch(a, map(PLANKS, 1)));
        assertTrue(ledger.bodies().contains("a"));
        var b = body("b");
        assertNotNull(ledger.stow(b));
        assertTrue(ledger.bodies().contains("b"));
    }

    // ---- snapshot ----

    @Test
    void snapshotIsJsonShaped() {
        Cell spot = new Cell(4, 64, 4);
        world.set(spot, TABLE);
        see(B, map(PLANKS, 4), 3);
        ledger.addContainer(A);
        ledger.track(body("a", LOG, 2));
        ledger.reserve("a", B, map(PLANKS, 1), 10);
        ledger.setNeed(map(PLANKS, 9));
        ledger.reportShortfall(map(LOG, 3), 1);
        ledger.noteStation(Recipe.Station.CRAFTING_TABLE, spot);
        var snap = ledger.snapshot(10);
        assertEquals(List.of("containers", "stored", "carried", "reservations", "need", "shortfall", "stations"),
            List.copyOf(snap.keySet()));
        var boxes = (List<?>) snap.get("containers");
        Map<String, Object> unseen = new LinkedHashMap<>();
        unseen.put("cell", "0,64,0");
        unseen.put("contents", Map.of());
        unseen.put("seen_by", null);
        unseen.put("seen_tick", -1L);
        assertEquals(unseen, boxes.get(0));
        assertEquals("5,64,0", ((Map<?, ?>) boxes.get(1)).get("cell"));
        assertEquals("seer", ((Map<?, ?>) boxes.get(1)).get("seen_by"));
        assertEquals(map(PLANKS, 4), snap.get("stored"));
        assertEquals(Map.of("a", map(LOG, 2)), snap.get("carried"));
        assertEquals(List.of(Map.of("body", "a", "cell", "5,64,0", "item", PLANKS, "count", 1,
            "expires", 10 + CrewStock.RESERVE_TTL)), snap.get("reservations"));
        assertEquals(map(PLANKS, 9), snap.get("need"));
        assertEquals(map(LOG, 3), snap.get("shortfall"));
        assertEquals(Map.of("crafting_table", "4,64,4"), snap.get("stations"));
        assertTrue(((List<?>) ledger.snapshot(10 + CrewStock.RESERVE_TTL).get("reservations")).isEmpty());
    }
}
