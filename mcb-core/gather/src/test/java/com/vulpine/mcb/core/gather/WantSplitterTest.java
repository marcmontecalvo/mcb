package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.ScriptedBody;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WantSplitterTest {
    private static final String OAK = "oak", BIRCH = "birch", LOGS = "#logs";
    private final Wants rules = new Wants(want -> want.equals(LOGS) ? List.of(OAK, BIRCH) : List.of(want));
    private final Body a = new ScriptedBody("a"), b = new ScriptedBody("b"), c = new ScriptedBody("c");
    private final Map<String, Map<String, Integer>> held = new LinkedHashMap<>();

    private final java.util.Set<String> unable = new java.util.HashSet<>(), free = new java.util.HashSet<>();

    private Map<String, Map<String, Integer>> divide(Map<String, Integer> wants, Body... bodies) {
        return WantSplitter.divide(wants, List.of(bodies), rules, body -> held.getOrDefault(body.id(), Map.of()),
            (body, want) -> body == b ? 0 : 1, (body, want) -> unable.contains(body.id()) ? -1 : free.contains(body.id()) ? 1 : 0);
    }

    @Test
    void whoCouldNotHaveItKeepsWhatItHasAndGetsNoMore() {
        held.put("a", Map.of(OAK, 6));
        unable.add("a");
        assertEquals(Map.of("a", Map.of(OAK, 6), "b", Map.of(OAK, 47), "c", Map.of(OAK, 47)), divide(wants(OAK, 100), a, b, c));
        unable.addAll(List.of("b", "c"));
        assertEquals(Map.of("a", Map.of(OAK, 6), "b", Map.of(), "c", Map.of()), divide(wants(OAK, 100), a, b, c));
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
    void aSmallWantGoesWholeToTheBestPlaced() {
        assertEquals(Map.of("a", Map.of(), "b", Map.of(OAK, 40)), divide(wants(OAK, 40), a, b));
    }

    @Test
    void aLargeWantIsShared() {
        assertEquals(Map.of("a", Map.of(OAK, 33), "b", Map.of(OAK, 34), "c", Map.of(OAK, 33)), divide(wants(OAK, 100), a, b, c));
    }

    @Test
    void theRestIsSharedByThoseWhoHaveSome() {
        held.put("a", Map.of(OAK, 6));
        held.put("c", Map.of(OAK, 6));
        assertEquals(Map.of("a", Map.of(OAK, 16), "b", Map.of(), "c", Map.of(OAK, 16)), divide(wants(OAK, 32), a, b, c));
    }

    @Test
    void whoIsAtItGoesOnBeforeWhoHasMore() {
        held.put("a", Map.of(OAK, 32));
        held.put("b", Map.of(OAK, 26));
        free.add("a");
        assertEquals(Map.of("a", Map.of(OAK, 32), "b", Map.of(OAK, 32)), divide(wants(OAK, 64), a, b));
    }

    @Test
    void oneTreesWorthIsSharedWithWhoHasSomeAndLessIsNot() {
        held.put("a", Map.of(OAK, 32));
        held.put("b", Map.of(OAK, 20));
        free.add("a");
        assertEquals(Map.of("a", Map.of(OAK, 38), "b", Map.of(OAK, 26)), divide(wants(OAK, 64), a, b));
        held.put("b", Map.of(OAK, 25));
        assertEquals(Map.of("a", Map.of(OAK, 32), "b", Map.of(OAK, 32)), divide(wants(OAK, 64), a, b));
    }

    @Test
    void eachKeepsWhatItHasAndTheHolderGetsTheRest() {
        held.put("a", Map.of(OAK, 6));
        held.put("b", Map.of(OAK, 2));
        assertEquals(Map.of("a", Map.of(OAK, 13), "b", Map.of(OAK, 2)), divide(wants(OAK, 15), a, b));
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
        var counts = Map.of(OAK, 5, BIRCH, 1);
        var wants = wants(LOGS, 4, OAK, 3);
        assertEquals(new Wants.Share(Map.of(OAK, 3, LOGS, 3), Map.of(OAK, 5, BIRCH, 1)), rules.share(wants, counts));
        assertEquals(Map.of(LOGS, 1), rules.shortage(wants, counts));
        assertEquals(Map.of(OAK, 3, LOGS, 4), divide(wants, a).get("a"));
    }

    @Test
    void whatIsThereBeyondTheWantShows() {
        assertEquals(Map.of(OAK, 9), rules.have(wants(OAK, 2), Map.of(OAK, 9)));
        assertEquals(Map.of(OAK, 7, LOGS, 5), rules.have(wants(LOGS, 2, OAK, 2), Map.of(OAK, 9, BIRCH, 3)));
        assertEquals(Map.of(), rules.have(wants(OAK, 2), Map.of(BIRCH, 1)));
    }

    @Test
    void thePlannerIsAskedForBothAGroupAndItsMember() {
        assertEquals(Map.of(OAK, 2, LOGS, 4), rules.planned(wants(OAK, 2, LOGS, 2), Map.of()));
        assertEquals(Map.of(OAK, 2, LOGS, 4), rules.planned(wants(OAK, 2, LOGS, 2), Map.of(OAK, 2)));
        assertEquals(Map.of(OAK, 2, LOGS, 2), rules.planned(wants(OAK, 2, LOGS, 2), Map.of(OAK, 2, BIRCH, 2)));
    }
}
