package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/**
 * The place a companion comes back to: only a healthy, dry stance on the ground counts (a shallow-water spot saved as
 * good drowned the bot at every later start), and it is written once per ten seconds while it changes.
 */
class SafeSpotTest {
    private static final Cell A = new Cell(10, 64, 10);
    private static final Cell B = new Cell(12, 64, 10);

    private final SafeSpot spot = new SafeSpot();

    @Test
    void aHealthyDryStanceOnTheGroundIsGood() {
        assertTrue(SafeSpot.good(true, 20.0, true, false));
        assertTrue(SafeSpot.good(true, SafeSpot.SAFE_HEALTH, true, false), "exactly the floor is still healthy");
        assertTrue(SafeSpot.good(true, 20.0, null, false), "a body that does not say it is airborne is not airborne");
    }

    @Test
    void nothingElseIsGood() {
        assertFalse(SafeSpot.good(false, 20.0, true, false), "a body that is not ready");
        assertFalse(SafeSpot.good(true, SafeSpot.SAFE_HEALTH - 0.5, true, false), "a hurt body");
        assertFalse(SafeSpot.good(true, 20.0, false, false), "in the air");
        assertFalse(SafeSpot.good(true, 20.0, true, true), "in water");
    }

    @Test
    void theFirstGoodStanceIsKeptAndWrittenAtOnce() {
        assertEquals(A, spot.offer(0, A, true));
        assertEquals(A, spot.lastGood());
        assertEquals(A, spot.written());
    }

    @Test
    void aNewCellIsNotWrittenBeforeTheThrottleRunsOut() {
        spot.offer(0, A, true);
        assertNull(spot.offer(SafeSpot.WRITE_EVERY_TICKS - 1, B, true), "too soon");
        assertEquals(B, spot.lastGood(), "but the memory moves on at once");
        assertEquals(A, spot.written());
        assertEquals(B, spot.offer(SafeSpot.WRITE_EVERY_TICKS, B, true), "written once the throttle has run out");
        assertEquals(B, spot.written());
    }

    @Test
    void anUnchangedCellIsNeverWrittenAgain() {
        spot.offer(0, A, true);
        assertNull(spot.offer(SafeSpot.WRITE_EVERY_TICKS * 3, A, true));
    }

    @Test
    void aBadStanceChangesNothing() {
        spot.offer(0, A, true);
        assertNull(spot.offer(SafeSpot.WRITE_EVERY_TICKS * 2, B, false));
        assertEquals(A, spot.lastGood());
        assertEquals(A, spot.written());
    }

    @Test
    void aForcedKeepWritesWhateverTheThrottleSays() {
        spot.offer(0, A, true);
        assertEquals(B, spot.keep(1, B), "a spawn or a despawn writes at once");
        assertEquals(B, spot.lastGood());
        assertEquals(B, spot.written());
    }

    @Test
    void forgettingDropsBothTheMemoryAndWhatWasWritten() {
        spot.offer(0, A, true);
        spot.forget();
        assertNull(spot.lastGood());
        assertNull(spot.written());
        assertEquals(A, spot.offer(1, A, true), "the same cell is written again after a forget");
    }

    @Test
    void aSpotLoadedFromTheFileIsWhatWasWrittenSoItIsNotWrittenBack() {
        spot.loaded(A);
        assertEquals(A, spot.written());
        assertNull(spot.lastGood(), "a loaded spot is where to start, not yet a place this body stood");
        assertNull(spot.offer(0, A, true));
        assertEquals(A, spot.lastGood());
    }
}
