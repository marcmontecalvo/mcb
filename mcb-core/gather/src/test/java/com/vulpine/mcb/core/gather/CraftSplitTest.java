package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.ScriptedBody;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CraftSplitTest {
    private static final String OAK = "oak", BIRCH = "birch", LOGS = "#logs", STICK = "stick", FURNACE = "furnace";
    private final Wants rules = new Wants(want -> want.equals(LOGS) ? List.of(OAK, BIRCH) : List.of(want));
    private final Body a = new ScriptedBody("a"), b = new ScriptedBody("b"), c = new ScriptedBody("c");
    private final Map<String, Map<String, Integer>> held = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> committed = new LinkedHashMap<>();
    private final Set<String> cannot = new HashSet<>();
    private final Map<String, Integer> perCraft = new LinkedHashMap<>();

    /** B has the cheapest plan, then A, then C. A body in {@code cannot} has no way to the inputs. */
    private Optional<CraftSplit.Unit> unit(Body body, String want) {
        if (cannot.contains(body.id())) return Optional.empty();
        return Optional.of(new CraftSplit.Unit(body == b ? 0 : body == a ? 1 : 2, perCraft.getOrDefault(want, 1)));
    }

    private Map<String, Map<String, Integer>> divide(Map<String, Integer> wants, Body... bodies) {
        return CraftSplit.divide(wants, List.of(bodies), rules, body -> held.getOrDefault(body.id(), Map.of()), body -> committed.getOrDefault(body.id(), Map.of()), this::unit);
    }

    private static Map<String, Integer> wants(Object... pairs) {
        var wants = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < pairs.length; i += 2) wants.put((String) pairs[i], (Integer) pairs[i + 1]);
        return wants;
    }

    @Test
    void nobodyGetsNothing() {
        assertEquals(Map.of(), divide(wants(OAK, 5)));
    }

    @Test
    void fiveFurnacesSplitThreeAndTwo() {
        assertEquals(Map.of("a", Map.of(FURNACE, 2), "b", Map.of(FURNACE, 3)), divide(wants(FURNACE, 5), a, b));
    }

    @Test
    void sixtyFourSticksAreSixteenCraftsOfEightEach() {
        perCraft.put(STICK, 4);
        assertEquals(Map.of("a", Map.of(STICK, 32), "b", Map.of(STICK, 32)), divide(wants(STICK, 64), a, b));
    }

    @Test
    void craftsAreWholeAndTheLargerPartsGoToTheCheaperPlans() {
        perCraft.put(STICK, 4);
        assertEquals(Map.of("a", Map.of(STICK, 20), "b", Map.of(STICK, 24), "c", Map.of(STICK, 20)),
            divide(wants(STICK, 64), a, b, c));
    }

    @Test
    void theLastCraftMakesOnlyWhatIsWanted() {
        perCraft.put(STICK, 4);
        assertEquals(Map.of("a", Map.of(STICK, 3), "b", Map.of(STICK, 4)), divide(wants(STICK, 7), a, b));
    }

    @Test
    void noMoreBodiesThanCrafts() {
        perCraft.put(STICK, 4);
        assertEquals(Map.of("a", Map.of(STICK, 4), "b", Map.of(STICK, 4), "c", Map.of()), divide(wants(STICK, 8), a, b, c));
    }

    @Test
    void aSingleItemIsNotSplit() {
        assertEquals(Map.of("a", Map.of(), "b", Map.of(FURNACE, 1)), divide(wants(FURNACE, 1), a, b));
    }

    @Test
    void thereIsNoMinimumShare() {
        assertEquals(Map.of("a", Map.of(OAK, 1), "b", Map.of(OAK, 1), "c", Map.of(OAK, 1)), divide(wants(OAK, 3), a, b, c));
    }

    @Test
    void aBodyThatCannotReachTheInputsGetsNone() {
        cannot.add("b");
        assertEquals(Map.of("a", Map.of(FURNACE, 3), "b", Map.of(), "c", Map.of(FURNACE, 2)), divide(wants(FURNACE, 5), a, b, c));
    }

    @Test
    void whenNobodyCanReachThemTheFirstBodyOwnsTheWantAndSaysWhy() {
        cannot.addAll(List.of("a", "b"));
        assertEquals(Map.of("a", Map.of(FURNACE, 5), "b", Map.of()), divide(wants(FURNACE, 5), a, b));
    }

    @Test
    void aBodyKeepsWhatItOwnsWhetherOrNotItCanMakeMore() {
        held.put("a", Map.of(FURNACE, 3));
        cannot.add("a");
        assertEquals(Map.of("a", Map.of(FURNACE, 3), "b", Map.of(FURNACE, 2)), divide(wants(FURNACE, 5), a, b));
    }

    @Test
    void eachKeepsWhatItHasAndTheRestIsSplit() {
        held.put("a", Map.of(OAK, 6));
        held.put("b", Map.of(OAK, 2));
        assertEquals(Map.of("a", Map.of(OAK, 9), "b", Map.of(OAK, 6)), divide(wants(OAK, 15), a, b));
    }

    @Test
    void aFreeBodyTakesNothingBelowWhatAnotherOwnsAndIsMaking() {
        held.put("a", Map.of(FURNACE, 4));
        assertEquals(Map.of("a", Map.of(FURNACE, 4), "b", Map.of(FURNACE, 1)), divide(wants(FURNACE, 5), a, b));
        held.put("a", Map.of(FURNACE, 5));
        assertEquals(Map.of("a", Map.of(FURNACE, 5), "b", Map.of()), divide(wants(FURNACE, 5), a, b));
    }

    /** What a body can make from inputs it holds is its own, owned or not yet made. */
    @Test
    void aBodyKeepsWhatItCanMakeFromWhatItHolds() {
        committed.put("a", Map.of(FURNACE, 3));
        assertEquals(Map.of("a", Map.of(FURNACE, 4), "b", Map.of(FURNACE, 2)), divide(wants(FURNACE, 6), a, b));
        held.put("a", Map.of(FURNACE, 2));
        assertEquals(Map.of("a", Map.of(FURNACE, 5), "b", Map.of(FURNACE, 1)), divide(wants(FURNACE, 6), a, b));
    }

    @Test
    void stockBeyondTheWantCountsOnce() {
        held.put("a", Map.of(OAK, 10));
        held.put("b", Map.of(OAK, 10));
        assertEquals(Map.of("a", Map.of(OAK, 10), "b", Map.of(OAK, 2)), divide(wants(OAK, 12), a, b));
    }

    @Test
    void anItemFillsItsOwnWantBeforeTheGroupsAndOnlyOne() {
        held.put("a", Map.of(OAK, 5));
        assertEquals(Map.of(OAK, 3, LOGS, 4), divide(wants(LOGS, 4, OAK, 3), a).get("a"));
    }
}
