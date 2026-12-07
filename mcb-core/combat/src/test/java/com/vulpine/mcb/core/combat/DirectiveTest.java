package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The live tactical order of one bot: what it says, how long it holds, and what a bad one is refused for. */
class DirectiveTest {
    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @Test
    void autoIsTheDefaultAndNeverExpires() {
        Directive d = Directive.parse(args(), "me", 1_000);
        assertEquals(Directive.Mode.AUTO, d.mode());
        assertTrue(d.active(Long.MAX_VALUE - 1));
        assertEquals(Directive.AUTO.mode(), d.mode());
        assertEquals("auto", Directive.AUTO.toMap(5_000).get("mode"));
        assertEquals(true, Directive.AUTO.toMap(5_000).get("active"));
    }

    @Test
    void anOrderHoldsForTheDefaultTtlThenReadsInactive() {
        Directive d = Directive.parse(args("mode", "focus", "target", "zombie"), "coord", 10_000);
        assertEquals(Directive.Mode.FOCUS, d.mode());
        assertEquals("zombie", d.target());
        assertEquals("coord", d.issuedBy());
        assertEquals(10_000, d.createdMs());
        assertEquals(35_000, d.expiresMs());
        assertTrue(d.active(34_999));
        assertFalse(d.active(35_000));
    }

    @Test
    void ttlSetsTheExpiryAndZeroOrLessMeansUntilCleared() {
        assertEquals(15_000, Directive.parse(args("mode", "hold", "ttl_s", 5), null, 10_000).expiresMs());
        assertEquals(10_500, Directive.parse(args("mode", "hold", "ttl_s", 0.5), null, 10_000).expiresMs());
        assertEquals(Directive.NEVER, Directive.parse(args("mode", "hold", "ttl_s", 0), null, 10_000).expiresMs());
        assertEquals(Directive.NEVER, Directive.parse(args("mode", "hold", "ttl_s", -3), null, 10_000).expiresMs());
        assertEquals(Directive.NEVER, Directive.parse(args("mode", "auto", "ttl_s", 9), null, 10_000).expiresMs());
    }

    @Test
    void everyModeParsesAndAnUnknownOneIsRefused() {
        for (String mode : List.of("auto", "focus", "protect", "regroup", "split", "kite", "hold", "flank")) {
            assertEquals(mode, Directive.parse(args("mode", mode), null, 0).mode().wire());
        }
        IllegalArgumentException bad =
                assertThrows(IllegalArgumentException.class, () -> Directive.parse(args("mode", "charge"), null, 0));
        assertTrue(bad.getMessage().startsWith("bad_request: mode"));
        assertThrows(IllegalArgumentException.class, () -> Directive.parse(args("mode", 3), null, 0));
        assertThrows(IllegalArgumentException.class, () -> Directive.parse(args("mode", "hold", "ttl_s", "soon"), null, 0));
    }

    @Test
    void positionReadsFromPosOrPositionAndMustBeThreeWholeNumbers() {
        assertEquals(new Cell(1, 64, -3),
                Directive.parse(args("mode", "hold", "pos", List.of(1, 64, -3)), null, 0).position());
        assertEquals(new Cell(4, 5, 6),
                Directive.parse(args("mode", "hold", "position", List.of(4.0, 5.0, 6.0)), null, 0).position());
        assertNull(Directive.parse(args("mode", "hold"), null, 0).position());
        assertThrows(IllegalArgumentException.class,
                () -> Directive.parse(args("mode", "hold", "pos", List.of(1, 2)), null, 0));
        assertThrows(IllegalArgumentException.class,
                () -> Directive.parse(args("mode", "hold", "pos", List.of(1, 2.5, 3)), null, 0));
    }

    @Test
    void textFieldsAreKeptOnlyWhenTheyAreStrings() {
        Directive d = Directive.parse(
                args("mode", "protect", "ally", "Alex", "weapon", "bow", "reason", "peel", "target", 7), null, 0);
        assertEquals("Alex", d.ally());
        assertEquals("bow", d.weapon());
        assertEquals("peel", d.reason());
        assertNull(d.target());
    }

    @Test
    void toMapCarriesOnlyWhatIsSetAndTheSecondsLeft() {
        Directive d = Directive.parse(args("mode", "regroup", "ally", "Alex", "pos", List.of(1, 2, 3),
                "weapon", "bow", "reason", "rally", "target", "zombie", "ttl_s", 10), "coord", 0);
        Map<String, Object> m = d.toMap(2_500);
        assertEquals("regroup", m.get("mode"));
        assertEquals(true, m.get("active"));
        assertEquals("Alex", m.get("ally"));
        assertEquals(List.of(1, 2, 3), m.get("position"));
        assertEquals("bow", m.get("weapon"));
        assertEquals("rally", m.get("reason"));
        assertEquals("zombie", m.get("target"));
        assertEquals("coord", m.get("issued_by"));
        assertEquals(7.5, m.get("remaining_s"));
        Map<String, Object> over = d.toMap(99_000);
        assertEquals(false, over.get("active"));
        assertEquals(0.0, over.get("remaining_s"));
        assertFalse(Directive.parse(args("mode", "hold", "ttl_s", 0), null, 0).toMap(1).containsKey("remaining_s"));
        assertFalse(Directive.AUTO.toMap(1).containsKey("target"));
    }
}
