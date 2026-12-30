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
        assertEquals(BLOCK, strokes.belongs(up(3), world::get));
        assertEquals(AIR, strokes.belongs(up(4), world::get));
        assertNull(strokes.belongs(up(1), world::get), "that is in its place");
        world.put(up(3), BLOCK);
        assertEquals(AIR, strokes.belongs(up(4), world::get), "one too many");
        world.put(up(4), AIR);
        for (int y = 0; y < 6; y++) assertNull(strokes.belongs(up(y), world::get), "all of it is down: " + y);
        column(world, piston("sticky_piston", true), HEAD, SLIME, SLIME, AIR, AIR);
        for (int y = 0; y < 6; y++) assertNull(strokes.belongs(up(y), world::get), "it stands as drawn: " + y);
        String moving = "minecraft:moving_piston[facing=up,type=sticky]";
        column(world, moving, moving, moving, AIR, AIR, AIR);
        for (int y = 0; y < 6; y++) assertNull(strokes.belongs(up(y), world::get), "it is on its way: " + y);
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
}
