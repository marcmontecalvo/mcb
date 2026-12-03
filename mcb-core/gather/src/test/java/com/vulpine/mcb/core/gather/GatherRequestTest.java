package com.vulpine.mcb.core.gather;

import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The request's options. */
class GatherRequestTest {
    private static GatherRequest read(Map<String, Object> extra) {
        var payload = new java.util.HashMap<String, Object>(Map.of("want", Map.of("minecraft:cobblestone", 1)));
        payload.putAll(extra);
        return GatherRequest.read(payload);
    }

    @Test
    void depositsAreFinishedByDefault() {
        assertTrue(read(Map.of()).finishDeposits());
    }

    @Test
    void finishingCanBeTurnedOff() {
        assertFalse(read(Map.of("finish_deposits", false)).finishDeposits());
        assertTrue(read(Map.of("finish_deposits", true)).finishDeposits());
    }

    @Test
    void finishingIsABoolean() {
        var error = assertThrows(IllegalArgumentException.class, () -> read(Map.of("finish_deposits", "no")));
        assertTrue(error.getMessage().contains("finish_deposits"), error.getMessage());
    }
}
