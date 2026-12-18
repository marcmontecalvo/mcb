package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RouteTest {
    @Test
    void aBodyInNoJobIsAlwaysIdleAndEveryCallToItsRouteIsHarmless() {
        Route none = Route.NONE;
        assertEquals(Pause.IDLE, none.pause());
        none.yieldBody(null);
        none.letGo("stop:give");
        none.rejoin(null);
        none.end("done");
    }

    @Test
    void aRouteDeclaresNoBreaksAndIsGuardedUnlessItSaysOtherwise() {
        assertFalse(Route.NONE.declaresBreaks());
        assertTrue(Route.NONE.guarded());
    }
}
