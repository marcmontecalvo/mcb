package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.Assignment.Due;
import com.vulpine.mcb.core.build.Assignment.Want;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Every cell goes whole to one body, with all it costs: who pays, who fetches, who hands over. */
class AssignmentTest {
    private static final String POT = "pot", LILY = "lily", ORCHID = "orchid", PLANK = "plank";

    private static Cell cell(int x) {
        return new Cell(x, 65, 0);
    }

    private static List<Want> row(int n, String item) {
        List<Want> out = new ArrayList<>();
        for (int x = 0; x < n; x++) out.add(new Want(cell(x), Map.of(item, 1)));
        return out;
    }

    /** Bodies in the given order, "a" first; a null map is a body with nothing. */
    private static Map<String, Map<String, Integer>> purses(Object... idAndItems) {
        Map<String, Map<String, Integer>> out = new LinkedHashMap<>();
        for (int i = 0; i < idAndItems.length; i += 2) {
            @SuppressWarnings("unchecked") Map<String, Integer> m = (Map<String, Integer>) idAndItems[i + 1];
            out.put((String) idAndItems[i], m);
        }
        return out;
    }

    private static Function<Cell, String> owner(int aUpTo) {
        return c -> c.x() < aUpTo ? "a" : "b";
    }

    private static Assignment of(List<Want> wants, Map<String, Map<String, Integer>> purses, Function<Cell, String> owner, Map<String, Integer> chests) {
        return Assignment.of(wants, purses, owner, chests, false);
    }

    @Test
    void ownersFetchTheirOwnCellsFromTheChests() {
        Assignment a = of(row(10, PLANK), purses("a", Map.of(), "b", Map.of()), owner(5), Map.of(PLANK, 64));
        assertEquals(new Due("a", Assignment.How.FETCH), a.due(cell(0)));
        assertEquals(new Due("b", Assignment.How.FETCH), a.due(cell(9)));
        assertEquals(Map.of(PLANK, 5), a.load("a", true, i -> true));
        assertEquals(Map.of(PLANK, 5), a.load("b", true, i -> true));
    }

    /** The owner of a stretch of ground had all 157 blocks over it, and ten bodies went from floor to floor for a few blocks each (live tower, December 30). */
    @Test
    void aBodyPaysFirstForTheCellsOfTheFloorItIsAt() {
        List<Want> wants = new ArrayList<>(row(5, PLANK));
        for (int x = 0; x < 5; x++) wants.add(new Want(new Cell(x, 125, 0), Map.of(PLANK, 1)));
        Assignment a = Assignment.of(wants, purses("a", Map.of(PLANK, 5), "b", Map.of()), c -> "a", Map.of(PLANK, 5), false,
            (body, c) -> body.equals("a") == c.y() > 100);
        assertEquals(new Due("a", Assignment.How.CARRIED), a.due(new Cell(0, 125, 0)));
        assertEquals(new Due("a", Assignment.How.FETCH), a.due(cell(0)), "the floor it is not at comes after");
        assertFalse(a.fetchesBeside("a"), "it has all it needs for the floor it is at");
        assertEquals(Map.of(PLANK, 5), a.refill("a", load -> load.get(PLANK) <= 5), "and what it packs anew is for that floor");

        Assignment empty = Assignment.of(wants, purses("a", Map.of(POT, 1), "b", Map.of(PLANK, 2)), c -> "a", Map.of(PLANK, 8), false,
            (body, c) -> body.equals("a") == c.y() > 100);
        assertTrue(empty.fetchesBeside("a"));
        assertEquals(new Due("b", Assignment.How.CARRIED), empty.due(cell(0)), "who is there with the blocks does it, whosever ground it is");
        assertEquals(Map.of(PLANK, 5), empty.load("a", true, load -> load.get(PLANK) <= 5));
    }

    /** What a body holds beyond every cell it pays for is its spare: what it puts into another's cell without a hand-off. */
    @Test
    void whatABodyHoldsBeyondItsCellsIsItsSpare() {
        Assignment a = of(row(10, PLANK), purses("a", Map.of(PLANK, 10), "b", Map.of(PLANK, 41, POT, 3)), c -> null, Map.of());
        assertEquals(10, a.queue("a"));
        assertEquals(Map.of(PLANK, 41, POT, 3), a.spare("b"));
        assertEquals(Map.of(), a.spare("a"), "a carries nothing that none of its cells uses");
        assertEquals(Map.of(), a.spare("nobody"));
        a.spare("b").clear();
        assertEquals(Map.of(PLANK, 41, POT, 3), a.spare("b"), "a copy");
    }

    /** What cannot go in yet is fetched in one load: a cell that comes to the body's part later is no trip of its own. */
    @Test
    void aBodyThatCarriesThingsForLaterGoesForNoMoreOfThem() {
        List<Want> wants = new ArrayList<>();
        for (int x = 0; x < 4; x++) wants.add(new Want(cell(x), Map.of(POT, 1), true));
        Assignment none = of(wants, purses("a", Map.of()), c -> "a", Map.of(POT, 4));
        assertEquals(Map.of(POT, 4), none.load("a", true, i -> true));
        Assignment some = of(wants, purses("a", Map.of(POT, 3)), c -> "a", Map.of(POT, 4));
        assertEquals(Map.of(), some.load("a", true, i -> true));
        wants.add(0, new Want(cell(9), Map.of(PLANK, 1)));
        Assignment now = of(wants, purses("a", Map.of(POT, 3)), c -> "a", Map.of(POT, 4, PLANK, 1));
        assertEquals(Map.of(POT, 4, PLANK, 1), now.load("a", true, i -> true), "on a trip it makes anyway it takes them along");
    }

    @Test
    void whatIsCarriedIsSpentFirstAndCountsInTheLoad() {
        Assignment a = of(row(10, PLANK), purses("a", Map.of(PLANK, 3), "b", Map.of()), owner(5), Map.of(PLANK, 64));
        assertEquals(new Due("a", Assignment.How.CARRIED), a.due(cell(2)));
        assertEquals(new Due("a", Assignment.How.FETCH), a.due(cell(3)));
        assertEquals(Map.of(PLANK, 5), a.load("a", true, i -> true), "totals to carry, not what is missing");
    }

    @Test
    void aBodyThatCarriesAllItsCellsCostHasNoLoad() {
        Assignment a = of(row(4, PLANK), purses("a", Map.of(PLANK, 4)), c -> "a", Map.of(PLANK, 64));
        assertTrue(a.load("a", true, i -> true).isEmpty());
        assertTrue(a.fetches("a").isEmpty());
    }

    @Test
    void allBodiesTogetherNeverCarryMoreThanTheCellsUse() {
        // a holds the whole bill: nothing is fetched although the chest is full; a places b's cells too
        Assignment a = of(row(10, PLANK), purses("a", Map.of(PLANK, 10), "b", Map.of()), owner(5), Map.of(PLANK, 64));
        assertTrue(a.fetches("b").isEmpty());
        assertEquals(new Due("a", Assignment.How.CARRIED), a.due(cell(9)));
        assertEquals(5, a.helping("a", "b").size());
    }

    @Test
    void aLoadStopsAtWhatTheChestsHold() {
        Assignment a = of(row(10, PLANK), purses("a", Map.of(), "b", Map.of()), owner(5), Map.of(PLANK, 7));
        assertEquals(5, a.fetches("a").size());
        assertEquals(2, a.fetches("b").size());
        assertEquals(3, a.unpaid("b").size());
    }

    @Test
    void anUnopenedChestMayHoldAnything() {
        Assignment a = Assignment.of(row(10, PLANK), purses("a", Map.of(), "b", Map.of()), owner(5), Map.of(), true);
        assertEquals(5, a.fetches("a").size());
        assertEquals(5, a.fetches("b").size());
    }

    @Test
    void aCellOfTwoItemsGoesWholeToOneBody() {
        List<Want> pots = List.of(new Want(cell(0), Map.of(POT, 1, LILY, 1)), new Want(cell(9), Map.of(POT, 1, ORCHID, 1)));
        Assignment a = of(pots, purses("a", Map.of(), "b", Map.of(), "c", Map.of()), owner(5), Map.of(POT, 2, LILY, 1, ORCHID, 1));
        assertEquals(Map.of(POT, 1, LILY, 1), a.load("a", true, i -> true));
        assertEquals(Map.of(POT, 1, ORCHID, 1), a.load("b", true, i -> true));
        assertTrue(a.load("c", true, i -> true).isEmpty());
    }

    @Test
    void halfACellThatCannotBeCompletedIsNeverFetched() {
        List<Want> pots = List.of(new Want(cell(0), Map.of(POT, 1, LILY, 1)));
        Assignment a = of(pots, purses("a", Map.of()), c -> "a", Map.of(POT, 1));
        assertTrue(a.load("a", true, i -> true).isEmpty());
        assertEquals(1, a.unpaid("a").size());
    }

    @Test
    void itemsHeldApartGoToTheBodyWithMostOfTheCell() {
        List<Want> pots = List.of(new Want(cell(0), Map.of(POT, 1, LILY, 1)), new Want(cell(9), Map.of(POT, 1, ORCHID, 1)));
        Assignment a = of(pots, purses("a", Map.of(POT, 2), "b", Map.of(LILY, 1, ORCHID, 1)), owner(5), Map.of());
        assertEquals(new Due("a", Assignment.How.HANDOVER), a.due(cell(0)), "a tie goes to the owner");
        assertEquals(new Due("b", Assignment.How.HANDOVER), a.due(cell(9)));
        assertEquals(Map.of(LILY, 1), a.gives("b"));
        assertEquals(Map.of(POT, 1), a.gives("a"));
    }

    @Test
    void aCellOfManyItemsIsCollectedUntilOneBodyHasThemAll() {
        List<Want> box = List.of(new Want(cell(0), Map.of(POT, 10, LILY, 1)));
        assertTrue(of(box, purses("a", Map.of(POT, 8, LILY, 1), "b", Map.of(POT, 2)), owner(5), Map.of()).collected(POT));
        Assignment fetching = of(box, purses("a", Map.of(POT, 8)), owner(5), Map.of(POT, 2, LILY, 1));
        assertTrue(fetching.collected(POT));
        assertFalse(fetching.collected(LILY), "one by one nobody is held up");
        assertFalse(of(box, purses("a", Map.of(POT, 10, LILY, 1)), owner(5), Map.of(POT, 2)).collected(POT));
    }

    @Test
    void aCellPaidPartlyFromAPurseAndPartlyFromAChestGoesToTheBodyWithThePurse() {
        List<Want> pots = List.of(new Want(cell(9), Map.of(POT, 1, ORCHID, 1)));
        Assignment a = of(pots, purses("a", Map.of(POT, 1), "b", Map.of()), owner(5), Map.of(ORCHID, 1));
        assertEquals(new Due("a", Assignment.How.FETCH), a.due(cell(9)));
        assertEquals(Map.of(POT, 1, ORCHID, 1), a.load("a", true, i -> true));
    }

    @Test
    void aLoadTakesCellsInOrderWhileTheyFit() {
        List<Want> wants = new ArrayList<>(row(3, PLANK));
        wants.add(new Want(cell(3), Map.of(POT, 1)));
        wants.add(new Want(cell(4), Map.of(PLANK, 1)));
        Assignment a = of(wants, purses("a", Map.of()), c -> "a", Map.of(PLANK, 64, POT, 1));
        assertEquals(Map.of(PLANK, 4), a.load("a", true, m -> m.size() <= 1), "the pot does not fit; the cells after it still do");
    }

    @Test
    void whatNobodyOwnsGoesToWhoeverCarriesIt() {
        Assignment a = of(row(2, PLANK), purses("a", Map.of(), "b", Map.of(PLANK, 2)), c -> null, Map.of());
        assertEquals(new Due("b", Assignment.How.CARRIED), a.due(cell(0)));
    }

    /** Structure is paid and fetched before the decor that cannot go in yet; the decor is left for a later load. */
    @Test
    void structureIsLoadedBeforeDecorAndDecorWaitsUnlessAhead() {
        List<Want> wants = List.of(new Want(cell(0), Map.of(POT, 1), true), new Want(cell(1), Map.of(PLANK, 1)),
            new Want(cell(2), Map.of(PLANK, 1)));
        Assignment a = of(wants, purses("a", Map.of()), c -> "a", Map.of(PLANK, 2, POT, 1));
        assertEquals(Map.of(PLANK, 2), a.load("a", false, i -> true), "decor is left for a later load");
        assertEquals(Map.of(PLANK, 2, POT, 1), a.load("a", true, i -> true), "ahead: it goes along");
    }

    @Test
    void whenTheLoadIsFullStructureWinsOverDecorEvenIfDecorComesFirst() {
        List<Want> wants = List.of(new Want(cell(0), Map.of(PLANK, 1)), new Want(cell(1), Map.of(POT, 1), true),
            new Want(cell(2), Map.of(PLANK, 1)));
        Assignment a = of(wants, purses("a", Map.of()), c -> "a", Map.of(PLANK, 2, POT, 1));
        assertEquals(Map.of(PLANK, 2), a.load("a", true, m -> m.size() <= 1), "the pot does not fit; the structure after it does");
    }

    @Test
    void aBodyWithOnlyDecorLeftToFetchStaysHomeWhileItCarriesDecor() {
        List<Want> wants = List.of(new Want(cell(0), Map.of(POT, 1), true), new Want(cell(1), Map.of(LILY, 1), true));
        Assignment a = of(wants, purses("a", Map.of(POT, 1)), c -> "a", Map.of(LILY, 1));
        assertTrue(a.carriesLater("a"));
        assertTrue(a.load("a", true, i -> true).isEmpty(), "no trip for decor alone");
    }

    /** A house half built: the cells already standing are not wants, so only the rest is carried or fetched. */
    @Test
    void aHalfBuiltHouseAssignsOnlyTheMissingCells() {
        List<Want> missing = new ArrayList<>(row(10, PLANK).subList(5, 10));
        Assignment a = of(missing, purses("a", Map.of(PLANK, 2)), c -> "a", Map.of(PLANK, 64));
        assertEquals(null, a.due(cell(0)), "a cell already built is nobody's");
        assertEquals(new Due("a", Assignment.How.CARRIED), a.due(cell(5)));
        assertEquals(new Due("a", Assignment.How.FETCH), a.due(cell(9)));
        assertEquals(Map.of(PLANK, 5), a.load("a", true, i -> true), "the bill is the rest, not the whole house");
    }

    @Test
    void aCellWhoseItemsAreNowhereStaysUnpaid() {
        Assignment a = of(row(1, PLANK), purses("a", Map.of()), c -> "a", Map.of());
        assertEquals(null, a.due(cell(0)));
        assertEquals(List.of(cell(0)), a.unpaid("a").stream().map(Want::cell).toList());
    }

    @Test
    void theQueueCountsOnlyCellsThatCanGoInNow() {
        List<Want> onlyLater = List.of(
            new Want(cell(0), Map.of(POT, 1), true),
            new Want(cell(1), Map.of(LILY, 1), true)
        );
        Assignment laterOnly = of(onlyLater, purses("b", Map.of(POT, 1)), c -> "b", Map.of(LILY, 1));
        assertEquals(0, laterOnly.queue("b"), "carrying or fetching only later=true wants leaves nothing to place now");
        assertEquals(List.of(), laterOnly.placeable("b"));

        List<Want> withStructure = List.of(
            new Want(cell(0), Map.of(POT, 1), true),
            new Want(cell(2), Map.of(PLANK, 1))
        );
        Assignment carriesNow = of(withStructure, purses("b", Map.of(POT, 1, PLANK, 1)), c -> "b", Map.of());
        assertEquals(1, carriesNow.queue("b"), "a carried cell that can go in is in the queue");
        assertEquals(List.of(cell(2)), carriesNow.placeable("b").stream().map(Want::cell).toList());

        Assignment fetchesNow = of(withStructure, purses("b", Map.of(POT, 1)), c -> "b", Map.of(PLANK, 1));
        assertEquals(1, fetchesNow.queue("b"), "a fetched cell that can go in is in the queue");
        assertEquals(List.of(), fetchesNow.placeable("b"), "what is still in the chests is not the body's to hand over");
    }
}
