package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.job.AgendaFixtures.TestRoute;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DelegatingRouteTest {
    private TestRoute worker;
    private final DelegatingRoute route = new DelegatingRoute(() -> worker);

    @Test
    void withoutAWorkerTheBodyIsBusyAndNothingIsGivenUp() {
        assertEquals(Pause.BUSY, route.pause());
        assertTrue(route.declaresBreaks());
        assertTrue(route.guarded());
        route.yieldBody(null);
        route.letGo("x");
        route.rejoin(null);
        route.end("x");
    }

    @Test
    void everyCallGoesToTheWorkerAsItIsNow() {
        worker = new TestRoute();
        worker.pause = Pause.BREAK;
        worker.declares = false;
        worker.guarded = false;
        assertEquals(Pause.BREAK, route.pause());
        assertFalse(route.declaresBreaks());
        assertFalse(route.guarded());
        route.letGo("stop:give");
        route.end("why");
        assertEquals("end why", worker.calls.getLast());
        assertEquals("letGo stop:give", worker.calls.getFirst());
        var replaced = new TestRoute();
        worker = replaced;
        route.letGo("again");
        assertEquals(1, replaced.calls.size());
    }
}
