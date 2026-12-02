package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.SourceFacts.DepositKind;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** Which blocks make a deposit, how a deposit is bounded and kept up to date, and what it covers of a want. */
class DepositBookTest {
    private static final String IRON_ORE = "minecraft:iron_ore", DEEP_IRON = "minecraft:deepslate_iron_ore",
        GOLD_ORE = "minecraft:gold_ore", REDSTONE_ORE = "minecraft:redstone_ore", REDSTONE = "minecraft:redstone",
        LEAVES = "minecraft:oak_leaves", BIRCH = "minecraft:birch_log", ANY_LOG = "#minecraft:logs",
        WATER = "minecraft:water", LAVA = "minecraft:lava",
        WET_STAIRS = "minecraft:oak_stairs[waterlogged=true]";

    private final GatherRig rig = new GatherRig();
    private final Set<Cell> kept = new HashSet<>();
    private Cell localHome;
    private final DepositBook book = newBook();

    private DepositBook newBook() {
        return new DepositBook(rig.pack, () -> rig.world, new Wants(new GatherPlanner(rig.pack)::members), kept::contains,
            () -> localHome);
    }

    private static Cell at(int x, int y, int z) { return new Cell(x, y, z); }

    private static Cell x(int x) { return at(x, 70, 0); }

    /** A line of {@code block} at y 70, along x from {@code from} to {@code to}. */
    private Set<Cell> line(int from, int to, String block) {
        var cells = new LinkedHashSet<Cell>();
        for (int x = from; x <= to; x++) {
            rig.put(x, 70, 0, block);
            cells.add(x(x));
        }
        return cells;
    }

    private Set<Cell> column(int x, int z, int height, String log) {
        var logs = new LinkedHashSet<Cell>();
        for (int y = 64; y < 64 + height; y++) {
            rig.put(x, y, z, log);
            logs.add(at(x, y, z));
        }
        return logs;
    }

    private void canopy(int x, int z, int height) {
        rig.put(x, 64 + height, z, LEAVES).put(x, 63 + height, z + 1, LEAVES);
    }

    private Deposit note(Cell cell) { return book.note(cell).orElseThrow(() -> new AssertionError("no deposit at " + cell)); }

    private void air(Cell cell) { rig.world.set(cell, "minecraft:air"); }

    @Test
    void theStoneAndDeepslateFormsOfAnOreAreOneVein() {
        line(0, 1, IRON_ORE);
        line(2, 3, DEEP_IRON);
        var vein = note(x(3));
        assertEquals(DepositKind.VEIN, vein.kind());
        assertEquals(RAW, vein.item());
        assertEquals(Set.of(x(0), x(1), x(2), x(3)), vein.cells());
        assertTrue(vein.blocks().containsAll(Set.of(IRON_ORE, DEEP_IRON)));
        assertFalse(vein.open());
        assertSame(vein, note(x(0)));
        assertEquals(List.of(vein), book.deposits());
    }

    @Test
    void anotherOreBesideAVeinIsNotPartOfIt() {
        line(0, 1, IRON_ORE);
        line(2, 3, GOLD_ORE);
        assertEquals(Set.of(x(0), x(1)), note(x(0)).cells());
        assertEquals(Set.of(x(2), x(3)), note(x(2)).cells());
        assertEquals(2, book.deposits().size());
    }

    @Test
    void aDiagonalNeighbourIsTheSameVein() {
        rig.put(0, 70, 0, IRON_ORE).put(1, 71, 1, IRON_ORE).put(2, 72, 2, IRON_ORE).put(4, 72, 2, IRON_ORE);
        assertEquals(Set.of(at(0, 70, 0), at(1, 71, 1), at(2, 72, 2)), note(at(0, 70, 0)).cells());
    }

    @Test
    void whatIsDugAnywhereOrIsNotThereMakesNoDeposit() {
        rig.put(0, 70, 0, STONE);
        rig.world.unload(at(5, 70, 0));
        assertTrue(book.note(at(0, 70, 0)).isEmpty());
        assertTrue(book.note(at(3, 70, 0)).isEmpty(), "air");
        assertTrue(book.note(at(5, 70, 0)).isEmpty(), "unloaded");
        assertTrue(book.deposits().isEmpty());
    }

    @Test
    void aFillThatMeetsAnUnloadedCellIsOpenAndALaterNoteBesideItFillsOn() {
        line(0, 2, IRON_ORE);
        rig.world.unload(x(3));
        var vein = note(x(0));
        assertTrue(vein.open());
        assertEquals(3, vein.cells().size());
        String id = vein.id();

        line(3, 5, IRON_ORE);
        var again = note(x(3));
        assertSame(vein, again);
        assertEquals(id, again.id());
        assertEquals(6, again.cells().size());
        assertFalse(again.open());
        assertEquals(1, book.deposits().size());
    }

    @Test
    void twoDepositsThatTurnOutToTouchMergeIntoTheOlderWithSeatsAndCounts() {
        line(0, 2, IRON_ORE);
        line(4, 6, IRON_ORE);
        rig.world.unload(x(3));
        var older = note(x(6));
        var younger = note(x(0));
        assertNotEquals(older.id(), younger.id());
        assertTrue(older.seat("b1", x(6)));
        assertTrue(younger.seat("b0", x(0)));
        book.breaking(x(6), "b1");
        air(x(6));
        book.breaking(x(0), "b0");
        air(x(0));
        book.refresh(older);
        book.refresh(younger);

        line(3, 3, IRON_ORE);
        var merged = note(x(3));
        assertSame(older, merged);
        assertEquals(Set.of(x(1), x(2), x(3), x(4), x(5)), merged.cells());
        assertEquals(2, merged.broken());
        assertEquals(Set.of("b0", "b1"), merged.seats().keySet());
        assertTrue(merged.started("b0"));
        assertTrue(merged.started("b1"));
        assertEquals(List.of(merged), book.deposits());
        assertSame(merged, book.get(younger.id()).orElseThrow(), "the old id still leads to it");
        assertSame(merged, younger.current());
        assertEquals(merged.cells(), younger.cells(), "who holds the old record reads the merged one");
        assertEquals(merged.id(), younger.id());
    }

    @Test
    void aBodySeatedOnBothKeepsOneSeatThatIsStarted() {
        line(0, 2, IRON_ORE);
        line(4, 6, IRON_ORE);
        rig.world.unload(x(3));
        var older = note(x(0));
        var younger = note(x(6));
        older.seat("b0", x(0));
        younger.seat("b0", x(5));
        book.breaking(x(6), "b0");
        air(x(6));
        book.refresh(younger);
        line(3, 3, IRON_ORE);
        var merged = note(x(3));
        assertEquals(new Deposit.Seat(x(5), true), merged.seats().get("b0"));
    }

    @Test
    void aBodySeatedOnBothThatStartedNeitherKeepsItsOlderSeat() {
        line(0, 2, IRON_ORE);
        line(4, 6, IRON_ORE);
        rig.world.unload(x(3));
        var older = note(x(0));
        var younger = note(x(6));
        older.seat("b0", x(0));
        younger.seat("b0", x(5));
        line(3, 3, IRON_ORE);
        var merged = note(x(3));
        assertEquals(new Deposit.Seat(x(0), false), merged.seats().get("b0"));
    }

    @Test
    void anOreThatCameBackWhereAVeinWasNamedIsReadWithThatVein() {
        line(0, 5, IRON_ORE);
        rig.world.unload(x(6));
        var vein = note(x(0));
        air(x(0));
        air(x(1));
        vein.finished();
        line(0, 0, IRON_ORE);
        assertSame(vein, note(x(0)));
        assertEquals(Set.of(x(0), x(2), x(3), x(4), x(5)), vein.cells());
        assertTrue(vein.open(), "its far end still runs into what is not loaded");
    }

    @Test
    void theIdIsTheKindTheItemAndTheLowestCellWhoeverNotesIt() {
        rig.put(0, 72, 0, IRON_ORE).put(1, 71, 0, IRON_ORE).put(2, 70, 0, IRON_ORE).put(3, 70, 0, IRON_ORE);
        var one = note(at(0, 72, 0));
        var other = newBook().note(at(3, 70, 0)).orElseThrow();
        assertEquals(one.id(), other.id());
        assertEquals("vein:" + RAW + "@2,70,0", one.id());
        air(at(2, 70, 0));
        book.refresh(one);
        assertEquals("vein:" + RAW + "@2,70,0", one.id(), "it does not move as the vein is mined");
    }

    @Test
    void aVeinMinedOutAndFoundThereAgainIsTheSameDeposit() {
        line(0, 1, IRON_ORE);
        var vein = note(x(0));
        air(x(0));
        air(x(1));
        assertTrue(vein.finished());
        line(0, 0, IRON_ORE);
        assertSame(vein, note(x(0)));
        assertEquals(Set.of(x(0)), vein.cells());
    }

    @Test
    void anIdThatWasMergedAwayCanBeFoundAfresh() {
        line(0, 2, IRON_ORE);
        line(4, 6, IRON_ORE);
        rig.world.unload(x(3));
        var older = note(x(0));
        var younger = note(x(4));
        String merged = younger.id();
        line(3, 3, IRON_ORE);
        note(x(3));
        for (int i = 0; i <= 6; i++) air(x(i));
        assertTrue(older.finished());
        line(4, 4, IRON_ORE);
        var fresh = note(x(4));
        assertNotSame(older, fresh);
        assertEquals(merged, fresh.id());
        assertSame(fresh, book.get(merged).orElseThrow());
    }

    @Test
    void aCellThatBecameAnotherOreIsNotedAsThatOre() {
        line(0, 1, IRON_ORE);
        var iron = note(x(0));
        rig.world.set(x(0), GOLD_ORE);
        var gold = note(x(0));
        assertNotSame(iron, gold);
        assertEquals(Set.of(x(0)), gold.cells());
        assertEquals(Set.of(x(1)), iron.cells());
    }

    @Test
    void aFillThatMeetsAHeldCellThatBecameAnotherOreTakesIt() {
        line(0, 1, IRON_ORE);
        var iron = note(x(0));
        rig.world.set(x(1), GOLD_ORE);
        rig.world.set(x(2), GOLD_ORE);
        assertEquals(Set.of(x(1), x(2)), note(x(2)).cells());
        assertEquals(Set.of(x(0)), iron.cells());
    }

    @Test
    void aRefillThroughABrokenMiddleStillSeesBothEnds() {
        line(0, 4, IRON_ORE);
        rig.world.unload(x(5));
        var vein = note(x(0));
        air(x(2));
        line(5, 6, IRON_ORE);
        assertSame(vein, note(x(5)));
        assertEquals(Set.of(x(0), x(1), x(3), x(4), x(5), x(6)), vein.cells());
        assertFalse(vein.open());
    }

    @Test
    void aHeldCellThatIsNotLoadedStillJoinsWhatIsNotedBesideIt() {
        line(0, 2, IRON_ORE);
        var vein = note(x(0));
        rig.world.unload(x(2));
        line(3, 3, IRON_ORE);
        assertSame(vein, note(x(3)));
        assertEquals(Set.of(x(0), x(1), x(2), x(3)), vein.cells());
        assertTrue(vein.open());
    }

    @Test
    void cellsThatNoLongerMatchAreDroppedAndCountAsBrokenOnlyWhenABodyBrokeThem() {
        line(0, 3, IRON_ORE);
        var vein = note(x(0));
        vein.seat("b0", x(0));
        book.breaking(x(0), "b0");
        assertEquals(4, vein.workable().size(), "it still stands while it is being broken");
        assertEquals(0, vein.broken());
        assertFalse(vein.started("b0"));

        air(x(0));
        air(x(3));
        assertEquals(List.of(x(1), x(2)), vein.workable());
        assertEquals(Set.of(x(1), x(2)), vein.cells());
        assertEquals(1, vein.broken(), "a player broke the other");
        assertTrue(vein.started("b0"));
        assertTrue(book.at(x(0)).isEmpty());
    }

    @Test
    void aBreakByAnUnseatedBodyCountsAndAnUnloadedCellIsNotDropped() {
        line(0, 2, IRON_ORE);
        var vein = note(x(0));
        book.breaking(x(0), "b9");
        book.breaking(at(9, 70, 9), "b9");
        air(x(0));
        rig.world.unload(x(2));
        book.refresh(vein);
        assertEquals(1, vein.broken());
        assertEquals(Set.of(x(1), x(2)), vein.cells());
        assertTrue(vein.seats().isEmpty());
    }

    @Test
    void startedIsReadFromTheLiveWorld() {
        line(0, 1, IRON_ORE);
        var vein = note(x(0));
        vein.seat("b0", x(0));
        book.breaking(x(0), "b0");
        air(x(0));
        assertTrue(vein.started("b0"));
        assertFalse(vein.started("b1"));
    }

    @Test
    void remainingIsTheWorkableCellsTimesWhatEachGives() {
        line(0, 2, REDSTONE_ORE);
        var vein = note(x(0));
        assertEquals(REDSTONE, vein.item());
        assertTrue(vein.perBlock() > 1, "redstone drops several: " + vein.perBlock());
        assertEquals(3 * vein.perBlock(), vein.remaining(), 1e-9);
        assertFalse(vein.finished());
        for (int i = 0; i <= 2; i++) air(x(i));
        assertEquals(0, vein.remaining(), 0);
        assertTrue(vein.finished());
    }

    @Test
    void wetUnknownAndKeptCellsAreNotWorkableAndDoNotHoldADepositOpen() {
        rig.put(0, 70, 0, IRON_ORE).put(1, 70, 0, IRON_ORE).put(2, 70, 0, IRON_ORE).put(3, 70, 0, IRON_ORE)
            .put(4, 70, 0, IRON_ORE).put(5, 70, 0, IRON_ORE);
        var vein = note(x(0));
        rig.put(0, 71, 0, WATER).put(1, 70, -1, LAVA).put(2, 70, 1, WET_STAIRS);
        rig.world.unload(at(5, 71, 0));
        kept.add(x(3));
        assertEquals(List.of(x(4)), vein.workable());
        assertEquals(1, vein.remaining(), 0);
        assertEquals(6, vein.cells().size(), "they stand, and are still the vein");
        rig.put(4, 71, 0, LAVA);
        assertTrue(vein.finished());
    }

    @Test
    void aLogBesideAnUnloadedCellIsStillWorkable() {
        column(0, 0, 3, LOG);
        var vein = note(at(0, 64, 0));
        rig.world.unload(at(1, 64, 0));
        assertEquals(3, vein.workable().size());
    }

    @Test
    void coverageSumsWhatFillsTheWantByTheGroupRules() {
        column(-5, 0, 4, LOG);
        canopy(-5, 0, 4);
        column(5, 5, 3, BIRCH);
        line(0, 2, IRON_ORE);
        note(at(-5, 64, 0));
        note(at(5, 64, 5));
        note(x(0));
        assertEquals(7, book.covered(ANY_LOG, Set.of()), 0);
        assertEquals(4, book.covered(LOG, Set.of()), 0);
        assertEquals(3, book.covered(RAW, Set.of()), 0);
        assertEquals(0, book.covered(COAL, Set.of()), 0);
    }

    @Test
    void coverageLeavesOutRejectedUnsealedAndMinedCells() {
        line(0, 4, IRON_ORE);
        note(x(0));
        rig.put(0, 71, 0, WATER);
        air(x(4));
        assertEquals(2, book.covered(RAW, Set.of(x(2))), 0, "1 and 3 are left");
        assertEquals(0, book.covered(RAW, Set.of(x(1), x(2), x(3))), 0);
        assertEquals(3, book.deposits().getFirst().workable().size(), "rejected cells stay anyone's to try");
    }

    @Test
    void aFellableTreeIsOneTreeDepositOfItsLogsWithOneSeat() {
        var logs = column(0, 0, 5, LOG);
        rig.put(1, 67, 0, LOG);
        logs.add(at(1, 67, 0));
        canopy(0, 0, 5);
        var tree = note(at(1, 67, 0));
        assertEquals(DepositKind.TREE, tree.kind());
        assertEquals(LOG, tree.item());
        assertEquals(logs, tree.cells());
        assertEquals("tree:" + LOG + "@0,64,0", tree.id());
        assertFalse(tree.open());
        assertSame(tree, note(at(0, 64, 0)));
        assertTrue(tree.seat("b0", at(0, 64, 0)));
        assertFalse(tree.seat("b1", at(0, 68, 0)), "a tree is one body's");
        assertTrue(tree.seat("b0", at(0, 65, 0)), "who has it moves its anchor");
        assertEquals(Set.of("b0"), tree.seats().keySet());
        tree.unseat("b0");
        assertTrue(tree.seat("b1", at(0, 68, 0)));
    }

    @Test
    void aLeaflessLogColumnIsALogVein() {
        var logs = column(0, 0, 4, LOG);
        logs.addAll(column(1, 0, 4, LOG));
        var vein = note(at(0, 64, 0));
        assertEquals(DepositKind.VEIN, vein.kind());
        assertEquals(LOG, vein.item());
        assertEquals(logs, vein.cells());
        assertEquals("vein:" + LOG + "@0,64,0", vein.id());
        assertTrue(vein.seat("b0", at(0, 64, 0)));
        assertTrue(vein.seat("b1", at(1, 67, 0)));
    }

    @Test
    void aGiantTrunkIsALogVein() {
        var logs = new LinkedHashSet<Cell>();
        for (int x = 0; x < 2; x++) for (int z = 0; z < 2; z++) logs.addAll(column(x, z, 4, LOG));
        rig.put(0, 68, 0, LEAVES);
        var vein = note(at(1, 64, 1));
        assertEquals(DepositKind.VEIN, vein.kind());
        assertEquals(logs, vein.cells());
    }

    @Test
    void aKeptLogNotesNothingAndIsNoPartOfALogVein() {
        column(0, 0, 3, LOG);
        kept.add(at(0, 64, 0));
        assertTrue(book.note(at(0, 64, 0)).isEmpty());
        assertEquals(Set.of(at(0, 65, 0), at(0, 66, 0)), note(at(0, 66, 0)).cells());
    }

    @Test
    void aTreeSeenInPartIsExtendedWhenTheRestComesIntoView() {
        var logs = column(0, 0, 5, LOG);
        rig.put(1, 65, 0, LEAVES);
        rig.world.unload(at(0, 67, 0));
        var tree = note(at(0, 64, 0));
        assertEquals(DepositKind.TREE, tree.kind());
        assertEquals(3, tree.cells().size());
        rig.world.set(at(0, 67, 0), LOG);
        assertSame(tree, note(at(0, 68, 0)));
        assertEquals(logs, tree.cells());
    }

    /** One trunk with leaves low and high, its middle not loaded: two trees until the middle comes into view. */
    private Deposit[] seenAsTwo() {
        column(0, 0, 7, LOG);
        rig.put(1, 65, 0, LEAVES).put(1, 69, 0, LEAVES);
        rig.world.unload(at(0, 67, 0));
        var lower = note(at(0, 64, 0));
        var upper = note(at(0, 69, 0));
        assertEquals(DepositKind.TREE, lower.kind());
        assertEquals(DepositKind.TREE, upper.kind());
        assertTrue(lower != upper);
        return new Deposit[] {lower, upper};
    }

    @Test
    void twoTreesThatShowToBeOneKeepTheSeatOfWhoStarted() {
        var two = seenAsTwo();
        two[0].seat("b0", at(0, 64, 0));
        two[1].seat("b1", at(0, 69, 0));
        book.breaking(at(0, 70, 0), "b1");
        air(at(0, 70, 0));
        book.refresh(two[1]);
        rig.world.set(at(0, 67, 0), LOG);
        var tree = note(at(0, 67, 0));
        assertSame(two[0], tree);
        assertEquals(Map.of("b1", new Deposit.Seat(at(0, 69, 0), true)), tree.seats());
        assertEquals(6, tree.cells().size());
        assertEquals(1, tree.broken());
    }

    @Test
    void twoTreesThatShowToBeOneElseKeepTheOlderSeat() {
        var two = seenAsTwo();
        two[0].seat("b0", at(0, 64, 0));
        two[1].seat("b1", at(0, 69, 0));
        rig.world.set(at(0, 67, 0), LOG);
        assertEquals(Set.of("b0"), note(at(0, 67, 0)).seats().keySet());
    }

    @Test
    void whoStartedTheOlderTreeStaysOnIt() {
        var two = seenAsTwo();
        two[0].seat("b0", at(0, 65, 0));
        two[1].seat("b1", at(0, 69, 0));
        book.breaking(at(0, 64, 0), "b0");
        air(at(0, 64, 0));
        book.refresh(two[0]);
        book.breaking(at(0, 70, 0), "b1");
        air(at(0, 70, 0));
        book.refresh(two[1]);
        rig.world.set(at(0, 67, 0), LOG);
        assertEquals(Set.of("b0"), note(at(0, 67, 0)).seats().keySet());
    }

    @Test
    void aTreeGrownAgainWhereOneStoodIsTheSameDeposit() {
        var logs = column(0, 0, 4, LOG);
        canopy(0, 0, 4);
        var tree = note(at(0, 64, 0));
        logs.forEach(this::air);
        assertTrue(tree.finished());
        column(0, 0, 4, LOG);
        assertSame(tree, note(at(0, 65, 0)));
        assertEquals(logs, tree.cells());
    }

    @Test
    void aLogVeinNobodySitsOnBecomesATreeWhenItShowsToBeOne() {
        var logs = column(0, 0, 5, LOG);
        rig.world.unload(at(0, 67, 0));
        var vein = note(at(0, 64, 0));
        assertEquals(DepositKind.VEIN, vein.kind());
        book.breaking(at(0, 64, 0), "b0");
        air(at(0, 64, 0));
        book.refresh(vein);
        rig.world.set(at(0, 67, 0), LOG);
        canopy(0, 0, 5);
        var tree = note(at(0, 68, 0));
        assertEquals(DepositKind.TREE, tree.kind());
        logs.remove(at(0, 64, 0));
        assertEquals(logs, tree.cells());
        assertEquals(1, tree.broken());
        assertEquals(List.of(tree), book.deposits());
        assertSame(tree, book.get(vein.id()).orElseThrow());
    }

    @Test
    void aLogVeinSomebodySitsOnStaysAVein() {
        var logs = column(0, 0, 5, LOG);
        rig.world.unload(at(0, 67, 0));
        var vein = note(at(0, 64, 0));
        vein.seat("b0", at(0, 64, 0));
        rig.world.set(at(0, 67, 0), LOG);
        canopy(0, 0, 5);
        assertSame(vein, note(at(0, 68, 0)));
        assertEquals(DepositKind.VEIN, vein.kind());
        assertEquals(logs, vein.cells());
    }

    @Test
    void aLocalJobNotesOnlyWhatIsRoundItsHome() {
        localHome = at(0, 70, 0);
        line(20, 30, IRON_ORE);
        var vein = note(x(20));
        assertEquals(Set.of(x(20), x(21), x(22), x(23), x(24)), vein.cells());
        assertFalse(vein.open(), "what is outside is not unloaded, only no business of this job");
        assertTrue(book.note(x(25)).isEmpty());
        assertTrue(book.note(x(30)).isEmpty());
        assertEquals(1, book.deposits().size());
    }

    @Test
    void aBodyThatLeavesGivesUpItsSeats() {
        line(0, 1, IRON_ORE);
        line(5, 6, IRON_ORE);
        var one = note(x(0));
        var two = note(x(5));
        one.seat("b0", x(0));
        two.seat("b0", x(5));
        two.seat("b1", x(6));
        book.unseat("b0");
        assertTrue(one.seats().isEmpty());
        assertEquals(Set.of("b1"), two.seats().keySet());
    }
}
