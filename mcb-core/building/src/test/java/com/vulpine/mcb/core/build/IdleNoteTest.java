package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** The idle-reason note: one line per change of why a body waits, so a lab log shows what each idle stretch was for. */
class IdleNoteTest {
    @Test
    void theFirstIdleIsToldWithBodyReasonAndWhatIsLeft() {
        IdleNote note = new IdleNote("b0");
        Map<String, Object> told = note.changed("no_stand_or_items", 3, 2, true);
        assertNotNull(told);
        assertEquals("b0", told.get("body"));
        assertEquals("no_stand_or_items", told.get("why"));
        assertEquals(3, told.get("cells"));
        assertEquals(2, told.get("deferred"));
        assertEquals(true, told.get("marooned"));
    }

    @Test
    void theSameIdleAgainIsNotToldAgain() {
        IdleNote note = new IdleNote("b0");
        assertNotNull(note.changed("nothing_ready", 3, 3, false));
        assertNull(note.changed("nothing_ready", 3, 3, false));
        assertNull(note.changed("nothing_ready", 3, 3, false));
    }

    @Test
    void aChangeOfReasonOrOfWhatIsLeftIsTold() {
        IdleNote note = new IdleNote("b0");
        note.changed("nothing_ready", 3, 3, false);
        assertNotNull(note.changed("waiting_for_stock", 3, 3, false));
        assertNotNull(note.changed("waiting_for_stock", 2, 3, false));
        assertNotNull(note.changed("waiting_for_stock", 2, 1, false));
        assertNotNull(note.changed("waiting_for_stock", 2, 1, true));
    }

    @Test
    void aBodyThatWorkedInBetweenTellsItsNextIdleEvenWhenItReadsTheSame() {
        IdleNote note = new IdleNote("b0");
        note.changed("nothing_ready", 3, 3, false);
        note.working();
        assertNotNull(note.changed("nothing_ready", 3, 3, false));
    }
}
