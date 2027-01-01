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
            OBSERVER = new Cell(3, 64, 0), FAR = new Cell(30, 64, 0), BEHIND = PISTON;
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
        machines.look(toPlace::contains, toPlace::contains, 0);
        machines.look(toPlace::contains, toPlace::contains, 1_000); // what flows has come to rest
        return machines;
    }

    @Test
    void whatLiesTogetherIsOneMachine() {
        assertEquals(List.of(4, 1), Machines.of(plan).stream().map(List::size).toList());
    }

    /** Nothing else can be done, so some of what waits has to go in: of each machine what has its turn first, and what is no machine's. */
    @Test
    void whatWaitsIsLetInByTurns() {
        Cell carried = new Cell(2, 66, 0), other = new Cell(9, 9, 9);
        plan.put(carried, "minecraft:observer[facing=up,powered=false]");
        Set<Cell> waiting = new HashSet<>(Set.of(carried, TORCH, OBSERVER, FAR, other));
        assertEquals(Set.of(carried, FAR, other), look().next(waiting));
        waiting.removeAll(Set.of(carried, FAR, other));
        assertEquals(Set.of(TORCH), look().next(waiting));
        waiting.remove(TORCH);
        assertEquals(Set.of(OBSERVER), look().next(waiting));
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

    /** The observer waited for the dust, the dust for the powder it lies on, and the powder for the observer under it (live base, January 1). */
    @Test
    void whatRestsOnWhatRestsOnAnObserverIsNotWaitedForByIt() {
        Cell powder = OBSERVER.offset(0, 1, 0), dust = OBSERVER.offset(0, 2, 0);
        plan.put(powder, "minecraft:green_concrete_powder");
        plan.put(dust, DUST);
        toPlace.clear();
        toPlace.addAll(List.of(OBSERVER, powder, dust));
        assertFalse(look().early(OBSERVER), "the dust lies on the powder, and that on the observer");
        toPlace.add(WIRE);
        assertTrue(look().early(OBSERVER));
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

    /** The wall that slides in the base: its observers found slime in their cells (December 25). */
    @Test
    void anObserverThatAPistonTakesAlongComesBeforeThePower() {
        plan.clear();
        toPlace.clear();
        Cell piston = new Cell(0, 64, 0), slime = new Cell(0, 64, 2), below = new Cell(0, 63, 2), carried = new Cell(0, 63, 1), carpet = new Cell(0, 63, 3),
            torch = new Cell(1, 64, 0), other = new Cell(2, 64, 0);
        plan.put(piston, "minecraft:sticky_piston[extended=true,facing=south]");
        plan.put(new Cell(0, 64, 1), "minecraft:piston_head[facing=south,short=false,type=sticky]");
        plan.put(slime, "minecraft:slime_block");
        plan.put(below, "minecraft:slime_block");
        plan.put(carpet, "minecraft:white_carpet");
        plan.put(carried, "minecraft:observer[facing=down,powered=false]");
        plan.put(torch, "minecraft:redstone_torch[lit=true]");
        plan.put(other, "minecraft:observer[facing=up,powered=false]");
        toPlace.addAll(List.of(carpet, carried, torch, other));
        assertTrue(look().early(torch) && look().early(carried) && look().early(other), "the carpet goes along");
        toPlace.remove(carpet);
        assertFalse(look().early(carried));
        assertTrue(look().early(torch) && look().early(other));
        toPlace.remove(carried);
        assertFalse(look().early(torch));
        assertTrue(look().early(other));
        Cell block = new Cell(0, 65, 2);
        plan.put(block, "minecraft:redstone_block");
        toPlace.add(block);
        assertFalse(look().early(block), "power that goes along comes first, too");
        assertTrue(look().early(torch));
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

    /** The first kelp farm: its observers are the wall of the pool they look into, and saw the water come (December 24). */
    @Test
    void whatAnObserverSetsOffComesAfterTheWaterItLooksAt() {
        Cell water = kelpFarm("minecraft:water[level=0]", DUST);
        assertFalse(look().early(OBSERVER), "it holds the water in");
        assertTrue(look().early(BEHIND), "nothing hears it yet");
        assertTrue(look().early(TORCH), "and power comes last");
        toPlace.remove(OBSERVER);
        assertTrue(look().early(BEHIND));
        toPlace.remove(water);
        assertFalse(look().early(BEHIND));
    }

    @Test
    void theWaterHasToComeToRestFirst() {
        Cell water = kelpFarm("minecraft:water[level=0]", DUST);
        Machines machines = new Machines(plan, new Latches(plan, new MemoryWorld()));
        machines.look(toPlace::contains, toPlace::contains, 100);
        toPlace.remove(water);
        machines.look(toPlace::contains, toPlace::contains, 110);
        assertTrue(machines.early(BEHIND), "the observer still gives its pulse");
        machines.look(toPlace::contains, toPlace::contains, 100 + Machines.SETTLE);
        assertFalse(machines.early(BEHIND));
    }

    @Test
    void whatRunsPastAnObserverComesFromItsSource() {
        Cell flow = kelpFarm("minecraft:water[level=3]", DUST), source = flow.offset(0, 1, -2), elsewhere = flow.offset(0, -1, 0);
        plan.put(flow.offset(0, 0, -1), "minecraft:water[level=2]");
        plan.put(flow.offset(0, 0, -2), "minecraft:water[level=8]");
        plan.put(source, "minecraft:water[level=0]");
        plan.put(elsewhere, "minecraft:water[level=0]");
        toPlace.add(source);
        assertTrue(look().early(BEHIND));
        toPlace.remove(source);
        toPlace.addAll(List.of(flow, elsewhere));
        assertFalse(look().early(BEHIND), "nobody pours what flows, and what is below does not come up");
    }

    @Test
    void theBlockBehindAnObserverPassesItsPulseOn() {
        kelpFarm("minecraft:kelp[age=0]", STONE);
        Cell on = BEHIND.offset(0, 1, 0);
        plan.put(on, DUST);
        toPlace.add(on);
        assertTrue(look().early(on));
        assertFalse(look().early(BEHIND), "a stone does nothing");
    }

    /** It could only go in after the water, and the water only after it. */
    @Test
    void whatHoldsTheWaterInDoesNotWaitForIt() {
        Cell flow = kelpFarm("minecraft:water[level=2]", "minecraft:piston[extended=false,facing=up]");
        plan.put(flow.offset(0, 0, -1), "minecraft:water[level=1]");
        Cell beside = flow.offset(0, 0, -2), source = BEHIND.offset(0, 0, -1);
        plan.put(beside, "minecraft:water[level=0]");
        toPlace.add(beside);
        assertTrue(look().early(BEHIND), "that water is held in by others");
        toPlace.remove(beside);
        plan.put(beside, "minecraft:stone");
        plan.put(OBSERVER.offset(0, 0, -1), "minecraft:water[level=1]");
        plan.put(source, "minecraft:water[level=0]");
        toPlace.add(source);
        assertFalse(look().early(BEHIND));
    }

    /** An observer at {@code OBSERVER} that looks east at what is given, with something behind it, and a torch. */
    private Cell kelpFarm(String watched, String behind) {
        plan.clear();
        toPlace.clear();
        Cell water = OBSERVER.offset(1, 0, 0);
        plan.put(OBSERVER, "minecraft:observer[facing=east,powered=false]");
        plan.put(water, watched);
        plan.put(BEHIND, behind);
        plan.put(TORCH, "minecraft:redstone_torch[lit=true]");
        toPlace.addAll(plan.keySet());
        return water;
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

    /** The carpet maker of the giant base stands still while its hopper is full. Filled last of all, it ran while it was built, and the bots mended what it had moved. */
    @Test
    void thePowerWaitsForWhatHoldsTheMachineStill() {
        Cell comparator = new Cell(1, 64, 1), block = new Cell(1, 64, 2), hopper = new Cell(1, 64, 3), front = new Cell(2, 64, 3);
        plan.put(comparator, "minecraft:comparator[facing=south,mode=compare,powered=true]");
        plan.put(block, STONE);
        plan.put(hopper, "minecraft:hopper[enabled=true,facing=east]");
        plan.put(front, "minecraft:furnace[facing=east,lit=false]");
        toPlace.clear();
        assertEquals(Set.of(hopper), Machines.gauges(plan));
        Machines machines = new Machines(plan, new Latches(plan, new MemoryWorld()));
        machines.look(c -> false, c -> false, hopper::equals, 1_000);
        assertTrue(machines.early(TORCH));
        assertTrue(machines.early(OBSERVER));
        assertFalse(machines.early(FAR));
        assertTrue(machines.awaits(TORCH, hopper::equals).contains(hopper));
        machines.look(c -> false, c -> false, c -> false, 1_001);
        assertFalse(machines.early(TORCH));

        plan.put(front, STONE);
        assertEquals(Set.of(hopper), Machines.gauges(plan), "nothing takes from it");
        for (String taker : List.of("chest[facing=east,type=single,waterlogged=false]", "hopper[enabled=true,facing=down]", "brewing_stand[has_bottle_0=false]")) {
            plan.put(front, "minecraft:" + taker);
            assertEquals(Set.of(), Machines.gauges(plan), "it would run out into the " + taker);
        }
        plan.put(front, STONE);
        plan.put(new Cell(1, 63, 3), "minecraft:hopper[enabled=true,facing=down]");
        assertEquals(Set.of(), Machines.gauges(plan), "the hopper under it empties it, as in a sorter");
        plan.remove(new Cell(1, 63, 3));
        plan.put(comparator, "minecraft:comparator[facing=south,mode=compare,powered=false]");
        assertEquals(Set.of(), Machines.gauges(plan), "it does not hold anything");
        plan.put(comparator, "minecraft:comparator[facing=south,mode=compare,powered=true]");
        plan.put(block, DUST);
        assertEquals(Set.of(), Machines.gauges(plan), "nothing is read through dust");
        plan.put(block, "minecraft:hopper[enabled=true,facing=down]");
        assertEquals(Set.of(block), Machines.gauges(plan), "read directly");
    }
}
