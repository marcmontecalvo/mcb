package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MachinesTest {
    private static final String DUST = "minecraft:redstone_wire[east=side,north=none,power=0,south=none,west=side]", STONE = "minecraft:stone";
    private static final Cell TORCH = new Cell(0, 64, 0), WIRE = new Cell(1, 64, 0), PISTON = new Cell(2, 64, 0), PUSHED = new Cell(2, 65, 0),
            OBSERVER = new Cell(3, 64, 0), FAR = new Cell(30, 64, 0);
    private final Map<Cell, String> plan = new LinkedHashMap<>();
    private final Set<Cell> toPlace = new HashSet<>();

    MachinesTest() {
        plan.put(TORCH, "minecraft:redstone_torch[lit=true]");
        plan.put(WIRE, DUST);
        plan.put(PISTON, "minecraft:piston[extended=false,facing=up]");
        plan.put(PUSHED, STONE);
        plan.put(OBSERVER, "minecraft:observer[facing=west,powered=false]");
        plan.put(FAR, "minecraft:redstone_torch[lit=true]");
        toPlace.addAll(plan.keySet());
    }

    private Machines look() {
        Machines machines = new Machines(plan, new Latches(plan, new MemoryWorld()));
        machines.look(toPlace::contains);
        return machines;
    }

    @Test
    void whatLiesTogetherIsOneMachine() {
        assertEquals(List.of(4, 1), Machines.of(plan).stream().map(List::size).toList());
    }

    @Test
    void thePowerComesAfterAllThatItMovesAndTheObserverAfterThat() {
        assertTrue(look().early(TORCH));
        assertTrue(look().early(OBSERVER));
        assertFalse(look().early(WIRE));
        assertFalse(look().early(FAR), "a torch by itself waits for nobody");
        toPlace.removeAll(List.of(WIRE, PISTON));
        assertTrue(look().early(TORCH), "what the piston pushes is not there yet");
        toPlace.remove(PUSHED);
        assertFalse(look().early(TORCH));
        assertTrue(look().early(OBSERVER));
        toPlace.remove(TORCH);
        assertFalse(look().early(OBSERVER));
    }

    @Test
    void whatRestsOnABlockOfRedstoneIsNotWaitedForByIt() {
        Cell block = new Cell(1, 63, 0);
        plan.put(block, "minecraft:redstone_block");
        toPlace.add(block);
        toPlace.removeAll(List.of(PISTON, PUSHED));
        assertFalse(look().early(block), "the dust lies on it");
        toPlace.add(PISTON);
        assertTrue(look().early(block));
    }

    /** Each held up what the other waited for, and four bots stood still (base machine, December 25). */
    @Test
    void whatRestsOnOneSourceIsNotWaitedForByAnother() {
        plan.clear();
        toPlace.clear();
        Cell block = new Cell(0, 64, 0), observer = new Cell(2, 64, 0), torch = new Cell(4, 64, 0);
        plan.put(block, "minecraft:redstone_block");
        plan.put(block.offset(0, 1, 0), "minecraft:powered_rail[powered=true,shape=east_west,waterlogged=false]");
        plan.put(observer, "minecraft:observer[facing=east,powered=false]");
        plan.put(observer.offset(0, 1, 0), "minecraft:comparator[facing=west,mode=compare,powered=true]");
        plan.put(observer.offset(0, 0, 1), "minecraft:redstone_wall_torch[facing=south,lit=true]");
        plan.put(torch, "minecraft:redstone_torch[lit=true]");
        toPlace.addAll(plan.keySet());
        assertFalse(look().early(block));
        assertFalse(look().early(torch));
        assertTrue(look().early(observer), "the power comes first");
        toPlace.removeAll(List.of(block, torch));
        assertFalse(look().early(observer), "the torch hangs on it");
    }

    @Test
    void aLatchThatWaitsForItsLockHoldsNoPowerBack() {
        plan.clear();
        toPlace.clear();
        Cell latch = new Cell(0, 64, 0), lock = new Cell(0, 64, 1), torch = new Cell(0, 64, 2);
        plan.put(latch, "minecraft:repeater[delay=1,facing=east,locked=true,powered=false]");
        plan.put(lock, "minecraft:repeater[delay=1,facing=south,locked=false,powered=true]");
        plan.put(torch, "minecraft:redstone_torch[lit=true]");
        toPlace.addAll(plan.keySet());
        assertTrue(look().early(torch), "the lock comes first");
        toPlace.remove(lock);
        assertFalse(look().early(torch));
    }

    @Test
    void aLeverIsWiredWhenSomethingHearsIt() {
        Cell handle = new Cell(50, 64, 0), wired = new Cell(60, 64, 0), piston = new Cell(70, 64, 0);
        String lever = "minecraft:lever[face=wall,facing=north,powered=false]";
        plan.put(handle, lever);
        plan.put(handle.offset(0, 0, 1), STONE);
        plan.put(wired, lever);
        plan.put(wired.offset(0, 0, 1), STONE);
        plan.put(wired.offset(0, 0, 2), DUST);
        plan.put(piston, lever);
        plan.put(piston.offset(0, 0, 1), STONE);
        plan.put(piston.offset(1, -1, 1), "minecraft:sticky_piston[extended=false,facing=up]"); // it reacts to power one above, too
        assertFalse(Machines.wired(handle, plan));
        assertTrue(Machines.wired(wired, plan));
        assertTrue(Machines.wired(piston, plan));
    }
}
