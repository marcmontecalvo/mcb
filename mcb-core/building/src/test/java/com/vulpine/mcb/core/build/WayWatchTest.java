package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** A walk that has not set out is called off when its way is closed, and nothing is searched while the way is untouched. */
class WayWatchTest {
    private static final String STONE = "minecraft:stone";
    private static final Cell FEET = new Cell(0, 65, 0), STAND = new Cell(8, 65, 0);

    private final MemoryWorld world = new MemoryWorld();
    private final ReachWork reach = new ReachWork(world, ShapeTable.vanilla(), ReachFixtures.blocks());
    private final WayWatch way = new WayWatch();
    private long version = 1;

    /** A corridor along x, {@code wide} cells across, with walls three high. */
    private void corridor(int wide) {
        world.fill(Box.of(new Cell(-2, 64, -1), new Cell(10, 68, wide)), STONE);
        world.fill(Box.of(new Cell(-1, 65, 0), new Cell(9, 67, wide - 1)), "minecraft:air");
        way.begin(version);
    }

    private boolean cut() {
        return way.cut(reach, world, FEET, STAND, ++version);
    }

    @Test
    void aBlockElsewhereIsNotSearchedFor() {
        corridor(1);
        assertFalse(cut());
        long before = reach.effort().reads();
        for (int i = 0; i < 50; i++) {
            world.set(new Cell(i, 80, 5), STONE);
            assertFalse(cut());
        }
        assertEquals(before, reach.effort().reads(), "cells read by searches");
    }

    @Test
    void aWallAcrossTheWayCutsItOff() {
        corridor(1);
        assertFalse(cut());
        world.set(new Cell(4, 65, 0), STONE);
        world.set(new Cell(4, 66, 0), STONE);
        assertTrue(cut());
    }

    @Test
    void aWayClosedBeforeTheFirstLookIsCutOffToo() {
        corridor(1);
        world.set(new Cell(4, 66, 0), STONE);
        world.set(new Cell(4, 65, 0), STONE);
        assertTrue(cut());
    }

    @Test
    void roundTheBlockIsAWayAndThatOneIsWatchedNext() {
        corridor(2);
        assertFalse(cut());
        for (int y = 65; y <= 66; y++) world.set(new Cell(4, y, 0), STONE);
        assertFalse(cut());
        for (int y = 65; y <= 66; y++) world.set(new Cell(4, y, 1), STONE);
        assertTrue(cut());
    }

    @Test
    void aHoleInTheFloorIsNoticed() {
        corridor(1);
        assertFalse(cut());
        for (int x = 2; x <= 6; x++) for (int y = 60; y <= 64; y++) world.set(new Cell(x, y, 0), "minecraft:air");
        assertTrue(cut());
    }

    @Test
    void theSameBoardIsNotLookedAtTwice() {
        corridor(1);
        world.set(new Cell(4, 65, 0), STONE);
        world.set(new Cell(4, 66, 0), STONE);
        assertFalse(way.cut(reach, world, FEET, STAND, version));
    }
}
