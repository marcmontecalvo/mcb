package com.vulpine.mcb.core.gather;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WantsTest {
    private static final String OAK = "oak", BIRCH = "birch", LOGS = "#logs";
    private final Wants rules = new Wants(want -> want.equals(LOGS) ? List.of(OAK, BIRCH) : List.of(want));

    private static Map<String, Integer> wants(Object... pairs) {
        var wants = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < pairs.length; i += 2) wants.put((String) pairs[i], (Integer) pairs[i + 1]);
        return wants;
    }

    @Test
    void anItemFillsItsOwnWantBeforeTheGroupsAndOnlyOne() {
        var counts = Map.of(OAK, 5, BIRCH, 1);
        var wants = wants(LOGS, 4, OAK, 3);
        assertEquals(new Wants.Share(Map.of(OAK, 3, LOGS, 3), Map.of(OAK, 5, BIRCH, 1)), rules.share(wants, counts));
        assertEquals(Map.of(LOGS, 1), rules.shortage(wants, counts));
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
