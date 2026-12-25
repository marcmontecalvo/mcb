package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A repeater that faces east, with the repeater that locks it on its south side. */
class LatchesTest {
    private static final Cell LATCH = new Cell(0, 64, 0), LOCK = new Cell(0, 64, 1);
    private final MemoryWorld world = new MemoryWorld();

    private static String latch(boolean locked, boolean on) {
        return "minecraft:repeater[delay=1,facing=east,locked=" + locked + ",powered=" + on + "]";
    }

    private static String lock(boolean on) {
        return "minecraft:repeater[delay=1,facing=south,locked=false,powered=" + on + "]";
    }

    private Latches drawn(boolean on) {
        Map<Cell, String> plan = new HashMap<>();
        plan.put(LATCH, latch(true, on));
        plan.put(LOCK, lock(true));
        plan.put(new Cell(0, 64, -1), "minecraft:repeater[delay=1,facing=south,locked=false,powered=true]"); // it runs the other way
        return new Latches(plan, world);
    }

    @Test
    void oneThatIsOffWaitsForItsLock() {
        Latches latches = drawn(false);
        assertTrue(latches.early(LATCH));
        assertFalse(latches.early(LOCK));
        world.set(LOCK, lock(false));
        assertTrue(latches.early(LATCH), "a lock without power locks nothing");
        world.set(LOCK, lock(true));
        assertFalse(latches.early(LATCH));
    }

    @Test
    void theLockOfOneThatIsOnWaitsUntilItIsOn() {
        Latches latches = drawn(true);
        assertFalse(latches.early(LATCH));
        assertTrue(latches.early(LOCK));
        world.set(LATCH, latch(false, false));
        assertTrue(latches.early(LOCK));
        world.set(LATCH, latch(false, true));
        assertFalse(latches.early(LOCK));
    }

    @Test
    void oneThatRemembersTheWrongThingIsTakenOutAgainOrItsLockIs() {
        world.set(LOCK, lock(true));
        world.set(LATCH, latch(true, true));
        assertEquals(List.of(LATCH), drawn(false).wrong());
        assertEquals(List.of(), drawn(true).wrong());
        world.set(LATCH, latch(true, false));
        assertEquals(List.of(LOCK), drawn(true).wrong());
        assertEquals(List.of(), drawn(false).wrong());
        world.set(LATCH, latch(false, true));
        assertEquals(List.of(), drawn(false).wrong(), "it is not locked: it shows what it gets, and remembers nothing");
    }

    @Test
    void anUnlockedRepeaterAndOneWithNoLockInThePlanAreNobodysBusiness() {
        Latches none = new Latches(Map.of(LATCH, latch(false, true), LOCK, lock(false)), world);
        assertTrue(none.none());
        assertFalse(none.early(LATCH));
        Latches alone = new Latches(Map.of(LATCH, latch(true, false)), world);
        assertTrue(alone.none());
        assertEquals(List.of(), alone.wrong());
    }

    @Test
    void aComparatorLocksToo() {
        Latches latches = new Latches(Map.of(LATCH, latch(true, false), LOCK, "minecraft:comparator[facing=south,mode=compare,powered=true]"), world);
        assertTrue(latches.early(LATCH));
        world.set(LOCK, "minecraft:comparator[facing=south,mode=compare,powered=true]");
        assertFalse(latches.early(LATCH));
    }
}
