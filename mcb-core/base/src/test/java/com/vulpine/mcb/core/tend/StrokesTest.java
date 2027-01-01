package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class StrokesTest {
    private static final String SLIME = "minecraft:slime_block", AIR = "minecraft:air", BLOCK = "minecraft:redstone_block";
    private final Map<Cell, String> plan = new HashMap<>(), world = new HashMap<>();

    private final java.util.function.Predicate<String> full = state -> !state.endsWith("carpet");

    private static Cell up(int y) {
        return new Cell(0, y, 0);
    }

    private static String piston(String kind, boolean out) {
        return "minecraft:" + kind + "[extended=" + out + ",facing=up]";
    }

    private void column(Map<Cell, String> into, String... states) {
        for (int y = 0; y < states.length; y++) into.put(up(y), states[y]);
    }

    private List<Integer> moved() {
        Strokes strokes = new Strokes(plan);
        return java.util.stream.IntStream.range(0, 8).filter(y -> strokes.moved(up(y), world::get)).boxed().toList();
    }

    private static final String HEAD = "minecraft:piston_head[facing=up,short=false,type=sticky]";

    /** The column of the base's machine, and the bots put a block too many into it. */
    @Test
    void aColumnPulledInIsRight() {
        column(plan, piston("sticky_piston", true), HEAD, SLIME, SLIME, BLOCK, AIR);
        column(world, piston("sticky_piston", false), SLIME, SLIME, BLOCK, AIR, AIR);
        assertEquals(List.of(1, 2, 3, 4), moved());
        assertEquals(Set.of(up(1), up(2), up(3), up(4)), new Strokes(plan).with(up(4)));
    }

    /** The top of the column is empty two ticks before the rest of it stands. */
    @Test
    void aColumnOnItsWayIsWaitedFor() {
        String moving = "minecraft:moving_piston[facing=up,type=sticky]";
        column(plan, piston("sticky_piston", true), HEAD, SLIME, SLIME, BLOCK, AIR);
        column(world, moving, moving, moving, moving, AIR, AIR);
        assertEquals(List.of(1, 2, 3, 4), moved());
    }

    @Test
    void aStickyPistonTakesOneBlockBackWithoutSlime() {
        column(plan, piston("sticky_piston", true), HEAD, "minecraft:stone", "minecraft:stone", AIR);
        column(world, piston("sticky_piston", false), "minecraft:stone", AIR, "minecraft:stone", AIR);
        assertEquals(List.of(1, 2), moved());
    }

    @Test
    void aColumnPushedOutIsRight() {
        column(plan, piston("piston", false), "minecraft:stone", "minecraft:sand", AIR, AIR);
        column(world, piston("piston", true), HEAD, "minecraft:stone", "minecraft:sand", AIR);
        assertEquals(List.of(1, 2, 3), moved());
    }

    /** Slime takes along what is beside it, but no glazed terracotta. */
    @Test
    void whatSticksGoesAlong() {
        Cell beside = new Cell(1, 2, 0), glazed = new Cell(-1, 2, 0);
        column(plan, piston("sticky_piston", true), HEAD, SLIME, AIR);
        plan.put(beside, "minecraft:observer[facing=east,powered=false]");
        plan.put(glazed, "minecraft:green_glazed_terracotta[facing=south]");
        column(world, piston("sticky_piston", false), SLIME, AIR, AIR);
        world.put(beside, AIR);
        world.put(beside.offset(0, -1, 0), "minecraft:observer[facing=east,powered=true]");
        world.put(glazed, plan.get(glazed));
        Strokes strokes = new Strokes(plan);
        assertEquals(List.of(1, 2), moved());
        assertTrue(strokes.moved(beside, world::get));
        assertTrue(strokes.moved(beside.offset(0, -1, 0), world::get));
        assertFalse(strokes.moved(glazed, world::get));
    }

    @Test
    void whatIsMissingOrTooManyIsStillWrong() {
        column(plan, piston("sticky_piston", true), HEAD, SLIME, BLOCK, AIR);
        column(world, piston("sticky_piston", false), SLIME, AIR, AIR, AIR);
        assertEquals(List.of(1, 2), moved(), "the block on top is gone");
        column(world, piston("sticky_piston", false), SLIME, "minecraft:dirt", BLOCK, AIR);
        assertEquals(List.of(), moved());
        column(world, piston("sticky_piston", true), HEAD, SLIME, BLOCK, AIR);
        assertEquals(List.of(), moved(), "it stands as drawn");
        world.remove(up(0));
        assertEquals(List.of(), moved(), "not loaded");
        assertEquals(Set.of(), new Strokes(plan).with(new Cell(9, 9, 9)));
    }

    /** The carpet machine of the base (December 30): its redstone block was put where it is drawn while the column was down, and it never ran again. */
    @Test
    void whatDidNotGoAlongBelongsWhereTheColumnIsNow() {
        column(plan, piston("sticky_piston", true), HEAD, SLIME, SLIME, BLOCK, AIR);
        column(world, piston("sticky_piston", false), SLIME, SLIME, AIR, BLOCK, AIR);
        Strokes strokes = new Strokes(plan);
        assertEquals(BLOCK, strokes.belongs(up(3), world::get, full));
        assertEquals(AIR, strokes.belongs(up(4), world::get, full));
        assertNull(strokes.belongs(up(1), world::get, full), "that is in its place");
        world.put(up(3), BLOCK);
        assertEquals(AIR, strokes.belongs(up(4), world::get, full), "one too many");
        world.put(up(4), AIR);
        for (int y = 0; y < 6; y++) assertNull(strokes.belongs(up(y), world::get, full), "all of it is down: " + y);
        column(world, piston("sticky_piston", true), HEAD, SLIME, SLIME, AIR, AIR);
        for (int y = 0; y < 6; y++) assertNull(strokes.belongs(up(y), world::get, full), "it stands as drawn: " + y);
        String moving = "minecraft:moving_piston[facing=up,type=sticky]";
        column(world, moving, moving, moving, AIR, AIR, AIR);
        for (int y = 0; y < 6; y++) assertNull(strokes.belongs(up(y), world::get, full), "it is on its way: " + y);
    }

    /** The carpet makers of the base (December 30): their pistons take the top slime along, and the carpets and the slime under it stay. */
    @Test
    void whatStaysBesideTheColumnIsNoneOfItsBusiness() {
        Cell piston = new Cell(0, 5, 0), top = new Cell(0, 5, -2);
        plan.put(piston, "minecraft:sticky_piston[extended=true,facing=north]");
        plan.put(new Cell(0, 5, -1), "minecraft:piston_head[facing=north,short=false,type=sticky]");
        world.put(piston, "minecraft:sticky_piston[extended=false,facing=north]");
        for (int y = 2; y <= 5; y++) {
            for (int z = -1; z >= -4; z--) {
                if (y < 5) plan.putIfAbsent(new Cell(0, y, -1), AIR);
                world.put(new Cell(0, y, z), AIR);
            }
            plan.put(new Cell(0, y, -2), SLIME);
            plan.put(new Cell(0, y, -3), "minecraft:white_carpet");
            world.put(new Cell(0, y, -2), SLIME);
            world.put(new Cell(0, y, -3), "minecraft:white_carpet");
        }
        world.put(top, AIR);
        world.put(new Cell(0, 5, -1), SLIME);
        Strokes strokes = new Strokes(plan);
        assertTrue(strokes.moved(top, world::get));
        for (Cell c : List.copyOf(world.keySet())) assertNull(strokes.belongs(c, world::get, full), c.text());
        world.put(new Cell(0, 5, -3), AIR);
        assertNull(strokes.belongs(top, world::get, full), "a carpet does not go along");
    }

    /** Slime stands where an observer belongs that should have gone along. */
    @Test
    void whatIsNotThereToGoAlongIsMissed() {
        column(plan, piston("sticky_piston", true), HEAD, SLIME, AIR);
        plan.put(new Cell(1, 2, 0), SLIME);
        plan.put(new Cell(1, 1, 0), "minecraft:observer[facing=east,powered=false]");
        column(world, piston("sticky_piston", false), SLIME, AIR, AIR);
        world.put(new Cell(1, 1, 0), SLIME);
        world.put(new Cell(1, 2, 0), AIR);
        assertEquals(List.of(), moved());
        world.put(new Cell(1, 0, 0), "minecraft:observer[facing=east,powered=false]");
        assertEquals(List.of(1, 2), moved());
    }

    @Test
    void aPlainPistonTakesNothingBack() {
        column(plan, piston("piston", true), HEAD, SLIME, AIR);
        column(world, piston("piston", false), SLIME, AIR, AIR);
        assertEquals(List.of(), moved());
    }

    private static Cell at(int x, int z) {
        return new Cell(x, 0, z);
    }

    /**
     * One row of the tower's hidden door, from above, drawn shut: a piston at (2, 3) holds another out at (0, 3), that one the wall's block at (0, 5),
     * and a third, at (2, 4), takes the block aside when it has come back. Open, the wall is a block short and there is one where a head is drawn:
     * the bots took that out and put the wall back, all night (live, January 1).
     */
    @Test
    void aDoorWhosePistonsMoveOneAnotherStandsOpen() {
        String west = "minecraft:sticky_piston[extended=%s,facing=west]", south = "minecraft:sticky_piston[extended=%s,facing=south]";
        String wall = "minecraft:gray_concrete", head = "minecraft:piston_head[facing=%s,short=false,type=sticky]";
        plan.putAll(Map.of(at(2, 3), west.formatted(true), at(1, 3), head.formatted("west"), at(0, 3), south.formatted(true), at(0, 4), head.formatted("south"),
            at(0, 5), wall, at(2, 4), west.formatted(true), at(1, 4), head.formatted("west")));
        world.putAll(Map.of(at(2, 3), west.formatted(false), at(1, 3), south.formatted(false), at(0, 3), AIR, at(0, 4), AIR, at(0, 5), AIR,
            at(2, 4), west.formatted(false), at(1, 4), wall));
        Strokes strokes = new Strokes(plan);
        for (Cell c : List.of(at(1, 3), at(0, 3), at(0, 4), at(0, 5), at(1, 4))) assertTrue(strokes.moved(c, world::get), c.text());
        assertTrue(strokes.with(at(1, 4)).contains(at(0, 5)));

        world.put(at(1, 4), AIR); // the block is gone: the wall lacks one
        assertFalse(strokes.moved(at(0, 5), world::get));
        world.put(at(1, 4), wall);
        world.put(at(1, 3), AIR); // so is a piston: nothing of this is its doing
        assertFalse(strokes.moved(at(0, 5), world::get));
    }
}
