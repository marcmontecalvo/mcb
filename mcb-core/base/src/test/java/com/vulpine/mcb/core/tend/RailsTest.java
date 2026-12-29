package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class RailsTest {
    private static final String AIR = "minecraft:air";
    private final Map<Cell, String> plan = new TreeMap<>();
    private final MemoryWorld world = new MemoryWorld();
    private final RailBed bed = new RailBed();

    private static String state(String kind, String shape) {
        return "minecraft:" + kind + "[shape=" + shape + ",waterlogged=false]";
    }

    private Cell draw(int x, int y, int z, String kind, String shape) {
        Cell c = new Cell(x, 64 + y, z);
        plan.put(c, state(kind, shape));
        return c;
    }

    private void lay(Cell c, String state) {
        bed.lay(c, state, RailBed.NS);
        world.set(c, state);
        show();
    }

    private void lift(Cell c) {
        bed.lift(c);
        world.set(c, AIR);
        show();
    }

    private void show() {
        for (Cell c : plan.keySet()) if (RailBed.rail(plan.get(c)) && bed.shape(c) != null) world.set(c, plan.get(c).replaceAll("shape=\\w+", "shape=" + bed.shape(c)));
    }

    /** A builder that takes whatever may go in, the last of the drawing first. */
    private void build(Rails rails) {
        for (int i = 0; i < 4 * plan.size() + 8; i++) {
            for (Cell top : rails.tops()) {
                String helper = rails.helper(top);
                if (helper != null && !RailBed.rail(world.state(top))) lay(top, helper);
                else if (helper == null && RailBed.rail(world.state(top))) lift(top);
            }
            for (Cell c : new TreeSet<>(plan.keySet()).descendingSet()) {
                if (world.state(c) != null && !world.state(c).equals(AIR) || rails.early(c)) continue;
                if (RailBed.rail(plan.get(c))) lay(c, plan.get(c));
                else world.set(c, plan.get(c));
                break;
            }
        }
    }

    private void stands() {
        for (Cell c : plan.keySet()) assertEquals(plan.get(c), world.state(c), c.text());
    }

    @Test
    void aDrawingWithoutRailsHasNothingToOrder() {
        plan.put(new Cell(0, 64, 0), "minecraft:stone");
        Rails rails = new Rails(plan, world);
        assertTrue(rails.none());
        assertTrue(rails.parts().isEmpty());
        assertTrue(rails.wrong().isEmpty());
        assertFalse(rails.early(new Cell(0, 64, 0)));
        assertNull(rails.helper(new Cell(0, 64, 0)));
        assertNull(rails.helped(new Cell(0, 64, 0)));
    }

    @Test
    void tracksSideBySideDoNotJoin() {
        for (int x = 0; x < 3; x++) for (int z = x; z < 7 - x; z++) draw(x, 0, z, "rail", "north_south");
        // the end of a track has an end free: beside one that is full it stays with its own
        Rails rails = new Rails(plan, world);
        assertEquals(Set.of(), rails.never());
        assertEquals(15, rails.order().size());
        build(rails);
        stands();
        assertTrue(rails.bent().isEmpty());
    }

    @Test
    void aRingOfRailsCloses() {
        draw(0, 0, 0, "rail", "south_east");
        draw(1, 0, 0, "powered_rail", "east_west");
        draw(2, 0, 0, "rail", "south_west");
        draw(2, 0, 1, "rail", "north_south");
        draw(2, 0, 2, "rail", "north_west");
        draw(1, 0, 2, "rail", "east_west");
        draw(0, 0, 2, "rail", "north_east");
        draw(0, 0, 1, "rail", "north_south");
        build(new Rails(plan, world));
        stands();
    }

    @Test
    void aSlopeAgainstAChestGetsAHelper() {
        for (int z = 0; z < 4; z++) draw(0, 0, z, "rail", "north_south");
        Cell slope = draw(0, 0, 4, "detector_rail", "ascending_south"), top = new Cell(0, 65, 5);
        plan.put(top, "minecraft:chest[facing=north,type=single,waterlogged=false]");
        Rails rails = new Rails(plan, world);
        assertEquals(Set.of(top), rails.tops());
        assertEquals(slope, rails.helped(top));
        assertTrue(rails.parts().contains(top));
        assertTrue(rails.early(top), "the chest waits for the slope");
        assertTrue(rails.early(slope), "the slope waits for its helper");
        build(rails);
        stands();
        assertNull(rails.helper(top));
        assertFalse(rails.early(top));
    }

    @Test
    void aSlopeWithNothingOverItLosesTheHelperAgain() {
        Cell slope = draw(0, 0, 0, "powered_rail", "ascending_east");
        Rails rails = new Rails(plan, world);
        Cell top = new Cell(1, 65, 0);
        assertNotNull(rails.helper(top));
        assertFalse(rails.parts().contains(top), "nothing is drawn there");
        build(rails);
        stands();
        assertEquals(AIR, world.state(top));
        assertEquals("ascending_east", bed.shape(slope));
    }

    @Test
    void oneThatLiesWrongComesOutWithThoseLaidAfterIt() {
        for (int z = 0; z < 4; z++) draw(0, 0, z, "rail", "north_south");
        Rails rails = new Rails(plan, world);
        build(rails);
        stands();
        assertTrue(rails.wrong().isEmpty());
        Cell third = rails.order().get(2), last = rails.order().get(3);
        world.set(third, state("rail", "east_west"));
        assertEquals(List.of(third), rails.bent());
        List<Cell> wrong = rails.wrong();
        assertEquals(Set.of(third, last), Set.copyOf(wrong));
        lift(third);
        assertTrue(rails.early(third), "the other one has to come out first");
        lift(last);
        assertFalse(rails.early(third));
        build(rails);
        stands();
    }

    @Test
    void whatTheDrawingHasOverASlopeComesOutWithIt() {
        Cell slope = draw(0, 0, 0, "powered_rail", "ascending_east"), top = new Cell(1, 65, 0);
        plan.put(top, "minecraft:stone");
        lay(slope, plan.get(slope));
        world.set(top, "minecraft:stone");
        Rails rails = new Rails(plan, world);
        assertEquals(List.of(slope), rails.bent());
        assertEquals(Set.of(slope, top), Set.copyOf(rails.wrong()));
        lift(slope);
        assertTrue(rails.early(slope));
        assertNull(rails.helper(top));
        world.set(top, AIR);
        build(rails);
        stands();
    }

    @Test
    void aSlopeUnderSomethingThatIsNotDrawnIsLeftAsItIs() {
        Cell slope = draw(0, 0, 0, "powered_rail", "ascending_east");
        lay(slope, plan.get(slope));
        world.set(new Cell(1, 65, 0), "minecraft:stone");
        Rails rails = new Rails(plan, world);
        assertEquals(List.of(slope), rails.bent());
        assertTrue(rails.wrong().isEmpty());
        assertNull(rails.helper(new Cell(1, 65, 0)));
    }

    @Test
    void whatNobodyCanLayIsNamedAndNotLaidOverAndOver() {
        Cell lone = draw(0, 0, 0, "rail", "south_east"); // a bend with nothing to bend it
        Rails rails = new Rails(plan, world);
        assertEquals(Set.of(lone), rails.never());
        lay(lone, plan.get(lone));
        assertEquals(List.of(lone), rails.bent());
        assertTrue(rails.amiss().isEmpty());
        assertTrue(rails.wrong().isEmpty());
    }
}
