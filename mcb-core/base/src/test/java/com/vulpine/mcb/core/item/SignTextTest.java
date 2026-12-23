package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.SignText.Side;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SignTextTest {
    static final Side ORES = new Side(List.of("", "Ores"), "orange", true), PLAIN = new Side(List.of("Exit"), "black", false);
    static final String DYE = "minecraft:orange_dye", GLOW = "minecraft:glow_ink_sac", WAX = "minecraft:honeycomb";

    @Test
    void aSideHasFourLines() {
        assertEquals(List.of("", "Ores", "", ""), ORES.lines());
        assertThrows(IllegalArgumentException.class, () -> new Side(List.of("a", "b", "c", "d", "e"), "black", false));
    }

    @Test
    void eachSideIsWrittenFromItsOwnAndTheWaxGoesOnLast() {
        SignText wanted = new SignText(ORES, PLAIN, true), now = SignText.BLANK;
        assertEquals(Map.of(DYE, 1, GLOW, 1, WAX, 1), wanted.cost(now));
        assertTrue(wanted.nextIsFront(now));
        assertEquals(Map.of(DYE, 1, GLOW, 1), wanted.cost(true, now));
        now = now.with(true, ORES);
        assertFalse(wanted.nextIsFront(now));
        assertEquals(Map.of(WAX, 1), wanted.cost(false, now));
        now = now.with(false, PLAIN);
        assertFalse(wanted.in(now), "not waxed yet");
        assertTrue(wanted.nextIsFront(now));
        assertEquals(Map.of(WAX, 1), wanted.cost(true, now));
        assertTrue(wanted.in(now.wax()));
    }

    @Test
    void aSideNobodyAskedForMaySayAnything() {
        SignText wanted = new SignText(null, PLAIN, false);
        assertFalse(wanted.nextIsFront(SignText.BLANK));
        assertTrue(wanted.in(new SignText(ORES, PLAIN, true)));
        assertFalse(new SignText(null, PLAIN, true).nextIsFront(new SignText(null, PLAIN, false)), "the wax goes on where the words are");
    }

    @Test
    void aWrongColorAndAGlowAreUndone() {
        SignText wanted = new SignText(new Side(List.of("", "Ores"), "black", false), null, false);
        assertEquals(Map.of("minecraft:black_dye", 1, "minecraft:ink_sac", 1), wanted.cost(new SignText(ORES, null, false)));
    }
}
