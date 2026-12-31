package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** How the floors of a tall site are shared out. */
class FloorsTest {
    private static final long EVERY = 600;

    /** {@code each} blocks to do at each height of so many floors of eight. */
    private static NavigableMap<Integer, Integer> work(int low, int floors, int each) {
        NavigableMap<Integer, Integer> out = new TreeMap<>();
        for (int y = low; y < low + 8 * floors; y++) out.put(y, each);
        return out;
    }

    /** All that is left can go in now. */
    private static boolean update(Floors floors, Map<String, Cell> at, NavigableMap<Integer, Integer> ready, long tick, long every) {
        return floors.update(at, ready, ready, tick, every);
    }

    private static Map<String, Cell> bodies(int... heights) {
        Map<String, Cell> out = new LinkedHashMap<>();
        for (int i = 0; i < heights.length; i++) out.put("b" + i, new Cell(5 * i, heights[i], 0));
        return out;
    }

    /** What was left of the live tower lay on forty floors, and each of ten bots had a shaft through all of them (December 31). */
    @Test
    void eachBodyHasTheFloorsNearestToItWithAsMuchToDoAsTheOthers() {
        Floors floors = new Floors();
        assertTrue(update(floors, bodies(300, 70, 180, 190), work(64, 32, 5), 0, EVERY));
        assertEquals("b1", floors.owner(64));
        assertEquals("b2", floors.owner(64 + 64));
        assertEquals("b3", floors.owner(64 + 130));
        assertEquals("b0", floors.owner(64 + 255));
        assertEquals("b1", floors.owner(10), "what is lower still is the lowest one's");
        assertEquals("heights 64 to 127", floors.words("b1"));
        assertEquals("from height 256 up", floors.words("b0"));
    }

    @Test
    void mostGoWhereMostIsLeftThoughLittleOfItCanGoInYet() {
        Floors floors = new Floors();
        NavigableMap<Integer, Integer> all = work(64, 32, 5);
        for (int y = 256; y < 320; y++) all.put(y, 40);
        assertTrue(floors.update(bodies(70, 130, 200, 300), work(64, 32, 5), all, 0, EVERY));
        assertEquals(List.of("b0", "b1", "b2", "b3"), List.of(floors.owner(230), floors.owner(255), floors.owner(285), floors.owner(310)));
    }

    @Test
    void aFewFloorsAreSharedOutByTheirGround() {
        Floors floors = new Floors();
        assertFalse(update(floors, bodies(64, 64, 64, 64), work(64, 5, 50), 0, EVERY));
        assertNull(floors.owner(70));
        NavigableMap<Integer, Integer> one = work(64, 2, 400);
        one.put(300, 5); // a spire on it does not make it tall
        assertFalse(update(floors, bodies(64, 64, 64, 64), one, 0, EVERY));
    }

    @Test
    void whoIsDoneWithItsFloorsGetsOthersButNotAtOnce() {
        Floors floors = new Floors();
        Map<String, Cell> at = bodies(70, 130, 200, 300);
        update(floors, at, work(64, 32, 5), 0, EVERY);
        NavigableMap<Integer, Integer> left = work(64 + 64, 24, 5);
        assertFalse(update(floors, at, left, 300, EVERY), "it has a bag full for them");
        assertTrue(update(floors, at, left, 700, EVERY));
        assertEquals(List.of("b0", "b1", "b2", "b3"), List.of(floors.owner(130), floors.owner(180), floors.owner(230), floors.owner(310)));
    }

    @Test
    void theOthersKeepTheirFloorsWhenOneIsDone() {
        Floors floors = new Floors();
        Map<String, Cell> at = bodies(70, 130, 200, 300);
        update(floors, at, work(64, 32, 5), 0, EVERY);
        NavigableMap<Integer, Integer> left = work(64, 32, 5);
        for (int y = 64; y < 128; y++) left.put(y, 0);
        for (int y = 256; y < 320; y++) left.put(y, 8);
        left.values().removeIf(n -> n == 0);
        assertTrue(update(floors, at, left, 700, EVERY));
        assertEquals("b0", floors.owner(130), "the nearer half of its neighbour's rather than the most, at the top");
        assertEquals(List.of("b1", "b2", "b2", "b3", "b3"), List.of(floors.owner(180), floors.owner(192), floors.owner(255), floors.owner(256), floors.owner(319)));
        assertFalse(update(floors, at, left, 1400, EVERY), "that there is more on some floors than on others moves nobody");
    }

    @Test
    void whoGoesOutForAWhileKeepsItsFloors() {
        Floors floors = new Floors();
        Map<String, Cell> at = bodies(70, 130, 200, 300);
        update(floors, at, work(64, 32, 5), 0, EVERY);
        assertFalse(update(floors, bodies(300, 200, 70, 130), work(64, 32, 5), 700, EVERY), "wherever they stand by now");
        at.remove("b2");
        assertFalse(update(floors, at, work(64, 32, 5), 1400, EVERY), "nor is all shared out anew while one is away");
        assertEquals("b2", floors.owner(200));
    }

    @Test
    void inTheEndTheGroundCountsAgain() {
        Floors floors = new Floors();
        update(floors, bodies(70, 130, 200, 300), work(64, 32, 5), 0, EVERY);
        assertTrue(update(floors, bodies(70, 130, 200, 300), work(64, 2, 20), 10, EVERY));
        assertFalse(floors.shared());
    }
}
