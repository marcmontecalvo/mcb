package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WalkRulesTest {
    private static final Cell A = new Cell(1, 2, 3), B = new Cell(4, 5, 6);

    @Test
    void openAddsNothing() {
        WalkRules r = WalkRules.OPEN;
        assertTrue(r.protectedCells().isEmpty());
        assertTrue(r.costlyCells().isEmpty());
        assertTrue(r.keepShut().isEmpty());
        assertTrue(r.reserved().isEmpty());
        assertFalse(r.noFallDamage());
    }

    @Test
    void whatOthersOwnIsAskedEachTimeAndKeptByEveryWither() {
        assertFalse(WalkRules.OPEN.others().test(A), "nobody owns anything");
        Set<Cell> theirs = new HashSet<>();
        WalkRules r = WalkRules.OPEN.withOthers(theirs::contains).withProtected(Set.of(B)).withCostly(Map.of(B, 40.0))
            .withKeepShut(Set.of(B)).withReserved(Map.of("minecraft:dirt", 8)).withNoFallDamage();
        assertFalse(r.others().test(A));
        theirs.add(A);
        assertTrue(r.others().test(A));
        theirs.clear();
        assertFalse(r.others().test(A));
        assertThrows(NullPointerException.class, () -> WalkRules.OPEN.withOthers(null));
    }

    @Test
    void eachWitherChangesOneRuleAndKeepsTheRest() {
        WalkRules r = WalkRules.OPEN.withProtected(Set.of(A)).withCostly(Map.of(B, 40.0)).withKeepShut(Set.of(B))
            .withReserved(Map.of("minecraft:dirt", 8)).withNoFallDamage();
        assertEquals(new WalkRules(Set.of(A), Map.of(B, 40.0), Set.of(B), Map.of("minecraft:dirt", 8), true), r);
    }

    @Test
    void thePurposeIsUntaggedByDefaultAndKeptByEveryWither() {
        assertEquals("", WalkRules.OPEN.purpose());
        assertEquals("", new WalkRules(Set.of(A), Map.of(), Set.of(), Map.of(), false).purpose());
        Set<Cell> theirs = Set.of(A);
        WalkRules r = WalkRules.OPEN.withPurpose("chest").withProtected(Set.of(A)).withCostly(Map.of(B, 40.0))
            .withKeepShut(Set.of(B)).withReserved(Map.of("minecraft:dirt", 8)).withNoFallDamage()
            .withOthers(theirs::contains);
        assertEquals("chest", r.purpose());
        assertEquals("chest", r.withoutOthers().purpose());
        WalkRules tagged = WalkRules.OPEN.withProtected(Set.of(A)).withNoFallDamage().withPurpose("pickup");
        assertEquals("pickup", tagged.purpose());
        assertEquals(Set.of(A), tagged.protectedCells());
        assertTrue(tagged.noFallDamage());
        assertThrows(NullPointerException.class, () -> WalkRules.OPEN.withPurpose(null));
    }

    @Test
    void rulesAreCopiedSoACallersLaterEditChangesNothing() {
        Set<Cell> cells = new HashSet<>(Set.of(A));
        Map<Cell, Double> costly = new HashMap<>(Map.of(A, 1.0));
        WalkRules r = WalkRules.OPEN.withProtected(cells).withCostly(costly);
        cells.add(B);
        costly.put(B, 2.0);
        assertEquals(Set.of(A), r.protectedCells());
        assertEquals(Map.of(A, 1.0), r.costlyCells());
        assertThrows(UnsupportedOperationException.class, () -> r.protectedCells().add(B));
    }

    @Test
    void nonsenseIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> WalkRules.OPEN.withCostly(Map.of(A, 0.0)));
        assertThrows(IllegalArgumentException.class, () -> WalkRules.OPEN.withCostly(Map.of(A, Double.POSITIVE_INFINITY)));
        assertThrows(IllegalArgumentException.class, () -> WalkRules.OPEN.withCostly(Map.of(A, Double.NaN)));
        assertThrows(IllegalArgumentException.class, () -> WalkRules.OPEN.withReserved(Map.of("minecraft:dirt", -1)));
    }
}
