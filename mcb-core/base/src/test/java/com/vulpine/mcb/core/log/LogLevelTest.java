package com.vulpine.mcb.core.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LogLevelTest {
    @Test
    void anAbsentLevelIsLab() {
        assertEquals(LogLevel.LAB, LogLevel.parse(null));
        assertEquals(LogLevel.LAB, LogLevel.parse(""));
    }

    @Test
    void namesParseIgnoringCaseAndSpace() {
        assertEquals(LogLevel.LIVE, LogLevel.parse("live"));
        assertEquals(LogLevel.LIVE, LogLevel.parse(" LIVE "));
        assertEquals(LogLevel.LAB, LogLevel.parse("Lab"));
    }

    @Test
    void anUnknownLevelFailsWithAReason() {
        IllegalArgumentException refused =
                assertThrows(IllegalArgumentException.class, () -> LogLevel.parse("loud"));
        assertTrue(refused.getMessage().startsWith("unknown_log_level"));
    }

    @Test
    void labKeepsEveryEvent() {
        assertTrue(LogLevel.LAB.keeps("policy_sample"));
        assertTrue(LogLevel.LAB.keeps("place_block_done"));
    }

    @Test
    void liveDropsThePerTickSampleOnly() {
        assertFalse(LogLevel.LIVE.keeps("policy_sample"));
        assertTrue(LogLevel.LIVE.keeps("place_block_done"));
        // /mcb status reads route_progress from the ring to see a stall; it must stay in it
        assertTrue(LogLevel.LIVE.keeps("route_progress"));
        assertTrue(LogLevel.LIVE.keeps("body_died"));
    }

    @Test
    void theWireNameRoundTrips() {
        for (LogLevel level : LogLevel.values()) {
            assertEquals(level, LogLevel.parse(level.wire()));
        }
    }
}
