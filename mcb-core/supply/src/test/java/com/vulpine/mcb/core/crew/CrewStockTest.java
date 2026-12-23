package com.vulpine.mcb.core.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.crew.CrewStock.Container;
import com.vulpine.mcb.core.crew.CrewStock.Reservation;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CrewStockTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String LOG = "minecraft:oak_log";
    private static final Cell A = new Cell(0, 64, 0);
    private static final Cell B = new Cell(5, 64, 0);
    /** A double chest facing north: left half at L, right half east of it. */
    private static final Cell L = new Cell(10, 64, 0);
    private static final Cell R = new Cell(11, 64, 0);

    private MemoryWorld world;
    private CrewStock stock;

    private static Map<String, Integer> map(Object... kv) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return m;
    }

    @BeforeEach
    void setUp() {
        world = new MemoryWorld();
        world.set(A, "minecraft:chest").set(B, "minecraft:barrel")
            .set(L, "minecraft:chest[facing=north,type=left]").set(R, "minecraft:chest[facing=north,type=right]");
        stock = new CrewStock(world);
    }

    @Test
    void addContainerIsUnseenAndNeverOverwritesWhatWasSeen() {
        stock.addContainer(A);
        Container c = stock.container(A).orElseThrow();
        assertFalse(c.known());
        assertEquals(-1, c.seenTick());
        assertNull(c.seenBy());
        assertTrue(c.contents().isEmpty());
        stock.observe(A, map(PLANKS, 3), 4, "bob");
        stock.addContainer(A);
        assertEquals(map(PLANKS, 3), stock.container(A).orElseThrow().contents());
    }

    @Test
    void observeKeepsPositiveCountsAndWhoSawThem() {
        stock.observe(A, map(PLANKS, 10, LOG, 0, "minecraft:coal", -1), 7, "ann");
        Container c = stock.container(A).orElseThrow();
        assertEquals(map(PLANKS, 10), c.contents());
        assertEquals(7, c.seenTick());
        assertEquals("ann", c.seenBy());
        assertTrue(c.known());
    }

    @Test
    void containersAreSortedStoredSumsAndForgetRemoves() {
        stock.observe(B, map(PLANKS, 4, LOG, 1), 1, "a");
        stock.observe(A, map(PLANKS, 6), 2, "b");
        assertEquals(List.of(A, B), stock.containers().stream().map(Container::cell).toList());
        assertEquals(map(LOG, 1, PLANKS, 10), stock.stored());
        stock.forget(A);
        assertTrue(stock.container(A).isEmpty());
        assertEquals(0, stock.available(A, PLANKS, "x", 0));
    }

    @Test
    void aBrokenContainerIsForgottenOnReadButAnUnloadedOneIsKept() {
        stock.observe(A, map(PLANKS, 5), 1, "a");
        stock.observe(B, map(PLANKS, 5), 1, "a");
        world.set(A, "minecraft:air");
        world.unload(B);
        assertEquals(List.of(B), stock.containers().stream().map(Container::cell).toList());
    }

    @Test
    void readingOneContainerSettlesOnlyThatCellAndItsOtherHalf() {
        MemoryWorld many = new MemoryWorld();
        int[] reads = {0};
        CrewStock big = new CrewStock(c -> {
            reads[0]++;
            return many.state(c);
        });
        for (int i = 0; i < 300; i++) {
            Cell c = new Cell(2 * i, 64, 40);
            many.set(c, "minecraft:barrel");
            big.observe(c, map(PLANKS, 1), 1, "a");
        }
        many.set(L, "minecraft:chest[facing=north,type=left]").set(R, "minecraft:chest[facing=north,type=right]");
        big.observe(R, map(LOG, 2), 1, "a");
        Cell gone = new Cell(0, 64, 40), broken = new Cell(2, 64, 40), asked = new Cell(4, 64, 40);
        many.set(gone, "minecraft:air").set(broken, "minecraft:air");

        reads[0] = 0;
        assertEquals(1, big.available(asked, PLANKS, "x", 1));
        assertTrue(big.container(R).isPresent());
        assertTrue(big.container(gone).isEmpty(), "the cell asked is settled against its live block");
        assertTrue(reads[0] < 20, reads[0] + " world reads for three containers");

        assertEquals(299, big.containers().size(), "the whole map is settled when the whole map is read");
    }

    @Test
    void aDoubleChestIsOneContainerWhicheverHalfWasOpened() {
        stock.observe(R, map(PLANKS, 40), 3, "ann");
        assertEquals(L, stock.key(R));
        assertEquals(L, stock.key(L));
        assertEquals(L, stock.container(R).orElseThrow().cell());
        assertEquals(L, stock.container(L).orElseThrow().cell());
        assertEquals(1, stock.containers().size());
        assertEquals(54, stock.slots(R));
        stock.observe(L, map(PLANKS, 30), 4, "bob");
        assertEquals(map(PLANKS, 30), stock.container(R).orElseThrow().contents());
        stock.addContainer(R);
        assertEquals(1, stock.containers().size());
        stock.reserve("bob", R, map(PLANKS, 10), 5);
        assertEquals(20, stock.available(L, PLANKS, "ann", 5));
        stock.release("bob", L);
        assertTrue(stock.reservations(5).isEmpty());
        stock.forget(R);
        assertTrue(stock.containers().isEmpty());
    }

    /** Two single chests at {@code west} and {@code west}+1 east: they join when the world says so. */
    private static void singles(MemoryWorld w, Cell west) {
        w.set(west, "minecraft:chest[facing=north,type=single]").set(west.offset(1, 0, 0), "minecraft:chest[facing=north,type=single]");
    }

    private static void join(MemoryWorld w, Cell west) {
        w.set(west, "minecraft:chest[facing=north,type=left]").set(west.offset(1, 0, 0), "minecraft:chest[facing=north,type=right]");
    }

    @Test
    void twoSeenChestsJoinedLaterAreOneContainerOfBoth() {
        singles(world, L);
        stock.observe(L, map(PLANKS, 3), 5, "ann");
        stock.observe(R, map(PLANKS, 1, LOG, 4), 2, "bob");
        stock.reserve("cid", R, map(LOG, 3), 6);
        assertEquals(2, stock.containers().size(), "two single chests are two containers");
        join(world, L);

        Container both = stock.container(R).orElseThrow();
        assertEquals(L, both.cell());
        assertEquals(map(LOG, 4, PLANKS, 4), both.contents());
        assertEquals(2, both.seenTick(), "as old as the older look");
        assertEquals("bob", both.seenBy());
        assertEquals(List.of(both), stock.containers());
        assertEquals(1, stock.available(L, LOG, "ann", 6), "a reservation made at the swallowed half still holds");
        assertEquals(3, stock.reservedAt(R, LOG, "ann", 6));
        stock.release("cid", L);
        assertTrue(stock.reservations(6).isEmpty());

        // The whole-map read merges as well, without a one-container read first.
        var other = new CrewStock(world);
        singles(world, L);
        other.observe(L, map(PLANKS, 3), 5, "ann");
        other.observe(R, map(PLANKS, 1), 7, "bob");
        join(world, L);
        assertEquals(List.of(new Container(L, map(PLANKS, 4), 5, "ann")), other.containers());
        assertEquals(map(PLANKS, 4), other.stored());
    }

    @Test
    void aSeenChestJoinedToOneNeverSeenIsUnopenedAndALookReplacesBothHalves() {
        // Seen at the half that is not the key, then joined.
        singles(world, L);
        stock.observe(R, map(LOG, 4), 2, "bob");
        join(world, L);
        assertEquals(List.of(new Container(L, Map.of(), -1, null)), stock.containers());
        assertFalse(stock.container(R).orElseThrow().known());

        // Seen at the key half, then joined: the key alone does not stand for the double.
        var keyed = new CrewStock(world);
        singles(world, L);
        keyed.observe(L, map(PLANKS, 3), 2, "ann");
        join(world, L);
        assertFalse(keyed.container(L).orElseThrow().known(), "half the double was never opened");
        assertEquals(1, keyed.containers().size());

        // A look at the joined chest replaces what either half said, before anything settled them.
        var looked = new CrewStock(world);
        singles(world, L);
        looked.observe(R, map(LOG, 4), 2, "bob");
        join(world, L);
        looked.observe(L, map(PLANKS, 9), 8, "ann");
        assertEquals(List.of(new Container(L, map(PLANKS, 9), 8, "ann")), looked.containers());

        // A double seen whole stays known.
        var whole = new CrewStock(world);
        whole.observe(R, map(PLANKS, 9), 8, "ann");
        assertTrue(whole.container(L).orElseThrow().known());
        assertEquals(List.of(new Container(L, map(PLANKS, 9), 8, "ann")), whole.containers());
    }

    @Test
    void forgettingADoubleDropsWhatEitherHalfSaid() {
        singles(world, L);
        stock.observe(R, map(LOG, 4), 2, "bob");
        join(world, L);
        stock.forget(L);
        assertTrue(stock.containers().isEmpty());
    }

    @Test
    void slotsAreTheBlocksOwnOrASingleChestsWhenUnseen() {
        assertEquals(27, stock.slots(A));
        world.unload(A);
        assertEquals(27, stock.slots(A));
        assertEquals(27, new CrewStock(null).slots(A));
    }

    @Test
    void withoutAWorldNothingIsPrunedOrJoined() {
        var blind = new CrewStock(null);
        blind.observe(R, map(LOG, 1), 1, "a");
        assertEquals(R, blind.key(R));
        assertEquals(R, blind.containers().getFirst().cell());
        assertNull(blind.world());
        assertEquals(world, stock.world());
    }

    @Test
    void reservationsCutOthersAvailabilityUntilReleasedOrExpired() {
        stock.observe(A, map(PLANKS, 20), 0, "x");
        stock.reserve("bob", A, map(PLANKS, 15, LOG, 0), 10);
        assertEquals(5, stock.available(A, PLANKS, "ann", 10));
        assertEquals(20, stock.available(A, PLANKS, "bob", 10));
        assertEquals(15, stock.reservedAt(A, PLANKS, "ann", 10));
        assertEquals(15, stock.reserved(PLANKS, "bob"::equals, 10));
        assertEquals(0, stock.reserved(PLANKS, "ann"::equals, 10));
        assertEquals(List.of(new Reservation("bob", A, PLANKS, 15, 10 + CrewStock.RESERVE_TTL)), stock.reservations(10));
        assertTrue(stock.reservations(10 + CrewStock.RESERVE_TTL).isEmpty());
        stock.renew("bob", 500);
        assertEquals(5, stock.available(A, PLANKS, "ann", 1000));
        stock.reserve("bob", A, map(PLANKS, 2), 1000);
        assertEquals(18, stock.available(A, PLANKS, "ann", 1000));
        stock.reserve("ann", B, map(LOG, 1), 1000);
        stock.releaseAll("bob");
        assertEquals(List.of("ann"), stock.reservations(1000).stream().map(Reservation::body).toList());
    }

    @Test
    void restoreLoadsAKnownContainerUnderItsKey() {
        stock.restore(R, map(LOG, 2, PLANKS, 0), "ann", false, null);
        Container c = stock.container(L).orElseThrow();
        assertEquals(map(LOG, 2), c.contents());
        assertEquals(0, c.seenTick());
        assertTrue(c.known());
        assertEquals("ann", c.seenBy());
    }

    private static void breakHalf(MemoryWorld w, Cell gone, Cell left) {
        w.set(gone, "minecraft:air").set(left, "minecraft:chest[facing=north,type=single]");
    }

    @Test
    void theLargerHalfStaysKnownAsASingleChestWhenTheSmallerIsBroken() {
        stock.observe(R, map(PLANKS, 40), 3, "ann");
        breakHalf(world, L, R);
        Container half = stock.container(R).orElseThrow();
        assertEquals(R, half.cell());
        assertFalse(half.known(), "which of the 40 planks were in this half is not known");
        assertTrue(half.contents().isEmpty());
        assertEquals(R, stock.key(R));
        assertEquals(27, stock.slots(R));
        assertTrue(stock.container(L).isEmpty());
        assertEquals(List.of(new Container(R, Map.of(), -1, null)), stock.containers());
        stock.observe(R, map(LOG, 2), 9, "bob");
        assertEquals(List.of(new Container(R, map(LOG, 2), 9, "bob")), stock.containers());
    }

    @Test
    void theCellsVersionMovesWhenAContainerComesOrGoesAndNotWhenOneIsSeenAgain() {
        long v = stock.cellsVersion();
        stock.addContainer(A);
        assertTrue(stock.cellsVersion() > v);
        v = stock.cellsVersion();
        stock.addContainer(A);
        stock.observe(A, map(PLANKS, 3), 1, "ann");
        stock.observe(A, map(PLANKS, 2), 2, "bob");
        assertEquals(v, stock.cellsVersion(), "a look at a known container changes no cell");
        stock.observe(B, map(LOG, 1), 3, "ann");
        assertTrue(stock.cellsVersion() > v);
        v = stock.cellsVersion();
        world.set(A, "minecraft:air");
        stock.containers();
        assertTrue(stock.cellsVersion() > v, "one found broken is gone");
        v = stock.cellsVersion();
        stock.forget(B);
        assertTrue(stock.cellsVersion() > v);
    }

    @Test
    void aReservationFollowsTheContainersRecordWhenChestsJoin() {
        singles(world, L);
        stock.observe(R, map(LOG, 4), 2, "bob");
        stock.reserve("cid", R, map(LOG, 3), 6);
        assertEquals(List.of(R), stock.reservations(6).stream().map(Reservation::cell).toList());
        join(world, L);
        assertEquals(List.of(new Reservation("cid", L, LOG, 3, 6 + CrewStock.RESERVE_TTL)), stock.reservations(6));
        assertEquals(3, stock.reservedAt(L, LOG, "ann", 6));
    }

    @Test
    void breakingTheSmallerHalfDropsReservationsUntilTheSurvivingHalfIsReRead() {
        stock.observe(R, map(LOG, 4), 2, "bob");
        stock.reserve("cid", R, map(LOG, 3), 6);
        assertEquals(List.of(L), stock.reservations(6).stream().map(Reservation::cell).toList());
        breakHalf(world, L, R);
        assertEquals(List.of(), stock.reservations(7), "unknown standing half holds no reservation");
        assertEquals(0, stock.reservedAt(R, LOG, "ann", 7));
        assertEquals(0, stock.reservedAt(L, LOG, "ann", 7));
        assertEquals(0, stock.reserved(LOG, "cid"::equals, 7));
        Container half = stock.container(R).orElseThrow();
        assertFalse(half.known());
        stock.observe(R, map(LOG, 2), 9, "bob");
        stock.reserve("cid", R, map(LOG, 2), 10);
        assertEquals(2, stock.reservedAt(R, LOG, "ann", 10));
    }

    @Test
    void breakingTheLargerHalfDropsReservationsEvenBeforeListingContainers() {
        stock.observe(L, map(LOG, 4), 2, "bob");
        stock.reserve("cid", R, map(LOG, 3), 6);
        breakHalf(world, R, L);
        // Settled directly via reservedAt and reserved without first calling containers()/reservations()
        assertEquals(0, stock.reservedAt(L, LOG, "ann", 7));
        assertEquals(0, stock.reserved(LOG, "cid"::equals, 7));
        assertEquals(List.of(), stock.reservations(7));
        assertFalse(stock.container(L).orElseThrow().known());
        stock.observe(L, map(LOG, 1), 8, "bob");
        stock.reserve("cid", L, map(LOG, 1), 9);
        assertEquals(1, stock.reservedAt(L, LOG, "ann", 9));
    }

    @Test
    void aReservationIsDroppedWhenBothHalvesAreBroken() {
        stock.observe(L, map(LOG, 4), 2, "bob");
        stock.reserve("cid", L, map(LOG, 3), 6);
        world.set(L, "minecraft:air").set(R, "minecraft:air");
        assertTrue(stock.reservations(7).isEmpty());
        assertEquals(0, stock.reserved(LOG, "cid"::equals, 7));
    }

    @Test
    void aReservationIsDroppedWhenASingleContainerIsBroken() {
        stock.observe(A, map(LOG, 4), 2, "bob");
        stock.reserve("cid", A, map(LOG, 3), 6);
        world.set(A, "minecraft:air");
        assertEquals(List.of(), stock.reservations(7));
        stock.observe(B, map(LOG, 4), 2, "bob");
        stock.reserve("cid", B, map(LOG, 3), 6);
        world.set(B, "minecraft:air");
        stock.containers();
        assertEquals(0, stock.reserved(LOG, "cid"::equals, 7));
    }

    @Test
    void aReservationAtAnUnloadedBrokenHalfIsKeptAsIs() {
        stock.observe(L, map(LOG, 4), 2, "bob");
        stock.reserve("cid", L, map(LOG, 3), 6);
        world.unload(R);
        assertEquals(3, stock.reserved(LOG, "cid"::equals, 7));
        assertEquals(1, stock.reservations(7).size());
    }

    @Test
    void forgettingAContainerDropsWhatWasReservedAtIt() {
        stock.observe(R, map(LOG, 4), 2, "bob");
        stock.reserve("cid", R, map(LOG, 3), 6);
        stock.observe(A, map(LOG, 4), 2, "bob");
        stock.reserve("cid", A, map(LOG, 1), 6);
        stock.forget(R);
        assertEquals(List.of(new Reservation("cid", A, LOG, 1, 6 + CrewStock.RESERVE_TTL)), stock.reservations(7));
    }

    @Test
    void stacksWithDataAreCountedByIdAndKeptApart() {
        String filter = LOG + "{\"minecraft:custom_name\":\"Filter\"}";
        stock.observe(A, map(LOG, 4, filter, 3), 2, "bob");
        Container box = stock.container(A).orElseThrow();
        assertEquals(Map.of(LOG, 7), box.contents());
        assertEquals(Map.of(filter, 3), box.exact());
        assertEquals(Map.of(LOG, 4, filter, 3), box.keyed());
        assertEquals(Map.of(LOG, 7), box.keyed(java.util.Set.of(PLANKS)).contents());
        assertEquals(Map.of(LOG, 4, filter, 3), box.keyed(java.util.Set.of(filter)).contents());
    }

    @Test
    void anEmptyDoubleLeavesItsSurvivingHalfKnownEmpty() {
        stock.observe(L, map(), 3, "ann");
        breakHalf(world, L, R);
        assertEquals(List.of(new Container(R, Map.of(), 3, "ann")), stock.containers());
        // A chest joined to it later is half seen, as for any chest seen single.
        var again = new CrewStock(world);
        again.observe(R, map(), 4, "ann");
        breakHalf(world, L, R);
        again.containers();
        world.set(L, "minecraft:chest[facing=north,type=left]").set(R, "minecraft:chest[facing=north,type=right]");
        assertFalse(again.container(L).orElseThrow().known());
    }

    @Test
    void theSmallerHalfStaysKnownWhenTheLargerIsBroken() {
        stock.observe(L, map(PLANKS, 40), 3, "ann");
        breakHalf(world, R, L);
        assertEquals(List.of(new Container(L, Map.of(), -1, null)), stock.containers());
        var empty = new CrewStock(world);
        world.set(L, "minecraft:chest[facing=north,type=left]").set(R, "minecraft:chest[facing=north,type=right]");
        empty.observe(L, map(), 5, "ann");
        breakHalf(world, R, L);
        assertEquals(new Container(L, Map.of(), 5, "ann"), empty.container(L).orElseThrow());
    }

    @Test
    void aDoubleWithAnUnloadedHalfIsKeptAsItIs() {
        stock.observe(L, map(PLANKS, 40), 3, "ann");
        world.unload(R);
        assertEquals(List.of(new Container(L, map(PLANKS, 40), 3, "ann")), stock.containers());
        assertEquals(40, stock.container(L).orElseThrow().contents().get(PLANKS));
    }

    @Test
    void aDoubleWhoseHalfIsBrokenAndReplacedByNothingLeavesNothing() {
        stock.observe(L, map(PLANKS, 40), 3, "ann");
        world.set(L, "minecraft:air").set(R, "minecraft:air");
        assertTrue(stock.containers().isEmpty());
        assertTrue(stock.container(R).isEmpty());
    }

    @Test
    void aWorldAdoptedLaterPrunesAndJoins() {
        var blind = new CrewStock(null);
        blind.observe(A, map(PLANKS, 1), 1, "a");
        blind.adopt(world);
        assertEquals(world, blind.world());
        world.set(A, "minecraft:air");
        assertTrue(blind.containers().isEmpty());
        blind.adopt(new MemoryWorld());
        assertEquals(world, blind.world(), "a stock that has a world keeps it");
    }
}
