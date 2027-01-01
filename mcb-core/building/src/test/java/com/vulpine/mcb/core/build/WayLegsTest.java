package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A body whose own search gave up is led along the walk the crew's map knows. */
class WayLegsTest {
    private static final String STONE = "minecraft:stone";
    private static final Cell FEET = new Cell(0, 65, 0), ABOVE = new Cell(0, 70, 0);

    private final MemoryWorld world = new MemoryWorld();
    private final ReachWork reach = new ReachWork(world, ShapeTable.vanilla(), ReachFixtures.blocks());
    private final WayLegs legs = new WayLegs();

    /** Two floors, the upper one five up, joined by steps at the far end only. */
    private void floors(boolean stairs) {
        world.fill(Box.of(new Cell(0, 64, 0), new Cell(40, 64, 4)), STONE);
        world.fill(Box.of(new Cell(0, 69, 0), new Cell(34, 69, 4)), STONE);
        if (stairs) for (int i = 0; i < 5; i++) world.set(new Cell(39 - i, 65 + i, 2), STONE);
    }

    private List<Cell> all() {
        List<Cell> out = new ArrayList<>();
        for (Cell c; (c = legs.next()) != null; ) out.add(c);
        return out;
    }

    @Test
    void theWayRoundToTheFloorAboveIsWalkedInLegs() {
        floors(true);
        assertTrue(legs.lead(reach, FEET, ABOVE, null));
        List<Cell> ends = all();
        assertEquals(ABOVE, ends.getLast());
        assertTrue(ends.size() >= 5, "legs " + ends);
        Cell from = FEET;
        for (Cell c : ends) {
            assertTrue(Math.abs(c.x() - from.x()) + Math.abs(c.z() - from.z()) <= 2 * WayLegs.LEG, from + " to " + c);
            assertTrue(reach.world().standable(c));
            from = c;
        }
        assertTrue(ends.stream().anyMatch(c -> c.x() > 30), "by the steps at the far end");
    }

    @Test
    void aWalkIsLedOnlyOnce() {
        floors(true);
        assertTrue(legs.lead(reach, FEET, ABOVE, null));
        assertFalse(legs.lead(reach, FEET, ABOVE, null));
        legs.none();
        assertNull(legs.next());
        assertTrue(legs.lead(reach, FEET, ABOVE, null));
    }

    @Test
    void thereAreNoLegsWhereNoWayIs() {
        floors(false);
        assertFalse(legs.lead(reach, FEET, ABOVE, null));
        assertNull(legs.next());
    }

    @Test
    void aShortWalkHasNone() {
        floors(true);
        assertFalse(legs.lead(reach, FEET, new Cell(5, 65, 0), null));
    }

    /** Live tower, December 30: a bot searched 29 times under a stand one floor up, for 1,614 ticks. */
    @Test
    void toAnotherFloorTheCrewsWayIsTakenFromTheStart() {
        floors(true);
        List<Cell> way = reach.wayOut(FEET, java.util.Map.of(), ABOVE::equals, 20_000, c -> 0, java.util.Set.of());
        assertTrue(legs.ahead(reach, FEET, ABOVE, way));
        assertEquals(ABOVE, all().getLast());
        assertTrue(legs.lead(reach, FEET, ABOVE, null), "when a leg fails it is still led once more");
        legs.none();
        assertFalse(legs.ahead(reach, FEET, ABOVE, null), "the crew knows no way");
        assertFalse(legs.ahead(reach, FEET, new Cell(20, 65, 0), way), "a near stand on its floor it finds by itself");
    }

    /** Live base, January 1: walks of 30 to 190 blocks on one floor were searched for in one piece, up to the limit, and again after each stretch. */
    @Test
    void aFarWalkOnOneFloorGoesInLegsToo() {
        floors(true);
        Cell far = new Cell(38, 65, 0);
        List<Cell> way = reach.wayOut(FEET, java.util.Map.of(), far::equals, 20_000, c -> 0, java.util.Set.of());
        assertTrue(legs.ahead(reach, FEET, far, way));
        assertEquals(far, all().getLast());
    }
}
