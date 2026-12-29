package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Watching what a build's redstone does beside what the drawing recorded. */
class CircuitsTest {
    private static final String LEVER = "minecraft:lever[face=floor,facing=north,powered=%s]", LAMP = "minecraft:redstone_lamp[lit=%s]",
            DUST = "minecraft:redstone_wire[east=side,north=none,power=%d,south=none,west=side]", PISTON = "minecraft:piston[extended=%s,facing=up]",
            OBSERVER = "minecraft:observer[facing=down,powered=%s]";
    private static final Cell A = new Cell(0, 64, 0), B = new Cell(1, 64, 0), C = new Cell(2, 64, 0), FAR = new Cell(30, 64, 0);
    private final MemoryWorld world = new MemoryWorld();
    private final Map<Cell, String> plan = new LinkedHashMap<>();

    /** Drawn, and standing just so. */
    private void drawn(Cell c, String state) {
        plan.put(c, state);
        world.set(c, state);
    }

    private Circuits watched(int ticks) {
        Circuits circuits = new Circuits(plan, world, ticks);
        for (int t = 0; t < 1_000 && !circuits.over(); t++) circuits.tick();
        assertTrue(circuits.over());
        return circuits;
    }

    @Test
    void aMachineThatRestsAsDrawnIsRight() {
        drawn(A, LEVER.formatted(true));
        drawn(B, DUST.formatted(15));
        drawn(C, LAMP.formatted(true));
        drawn(FAR, LAMP.formatted(false));
        plan.put(new Cell(3, 64, 0), "minecraft:stone");
        Circuits seen = watched(40);
        assertEquals(2, seen.machines().size());
        assertTrue(seen.asDrawn());
        assertEquals(3, seen.machines().getFirst().cells());
        assertEquals(Circuits.Verdict.AS_DRAWN, seen.machines().getFirst().verdict());
    }

    @Test
    void whatStaysOtherThanDrawnIsNamed() {
        drawn(A, LEVER.formatted(true));
        drawn(B, DUST.formatted(15));
        drawn(C, LAMP.formatted(true));
        world.set(B, DUST.formatted(0));
        world.set(C, LAMP.formatted(false));
        Circuits.Machine machine = watched(40).machines().getFirst();
        assertEquals(Circuits.Verdict.DIFFERS, machine.verdict());
        assertEquals(List.of(new Circuits.Difference(B, "power=15", "power=0"), new Circuits.Difference(C, "lit=true", "lit=false")), machine.differences());
    }

    @Test
    void aRailThatLiesAnotherWayIsNamed() {
        String rail = "minecraft:powered_rail[powered=true,shape=%s,waterlogged=false]";
        drawn(A, LEVER.formatted(true));
        drawn(B, rail.formatted("ascending_east"));
        world.set(B, rail.formatted("east_west"));
        assertEquals(List.of(new Circuits.Difference(B, "shape=ascending_east", "shape=east_west")), watched(40).machines().getFirst().differences());
    }

    @Test
    void howStrongDustIsDoesNotMatterAsLongAsItIsOn() {
        drawn(B, DUST.formatted(9));
        world.set(B, DUST.formatted(3));
        assertTrue(watched(40).asDrawn());
    }

    @Test
    void oneThatKeepsChangingRuns() {
        drawn(A, DUST.formatted(0));
        drawn(B, LAMP.formatted(true));
        Circuits circuits = new Circuits(plan, world, 60);
        for (int t = 0; !circuits.over(); t++) {
            world.set(B, LAMP.formatted(t / 10 % 2 == 0));
            circuits.tick();
        }
        assertEquals(Circuits.Verdict.RUNS, circuits.machines().getFirst().verdict());
        assertTrue(circuits.asDrawn(), "a clock was drawn at some moment of its beat");
    }

    @Test
    void whatIsStillComingToRestIsWaitedFor() {
        drawn(B, LAMP.formatted(false));
        Circuits circuits = new Circuits(plan, world, 40);
        for (int t = 0; !circuits.over(); t++) {
            world.set(B, LAMP.formatted(t < 10));
            circuits.tick();
        }
        assertEquals(Circuits.Verdict.AS_DRAWN, circuits.machines().getFirst().verdict());
    }

    @Test
    void aPartThatIsGoneIsNamedAlsoWhenTheRestRuns() {
        drawn(A, OBSERVER.formatted(false));
        drawn(B, PISTON.formatted(false));
        world.set(A, "minecraft:air");
        Circuits circuits = new Circuits(plan, world, 60);
        for (int t = 0; !circuits.over(); t++) {
            world.set(B, PISTON.formatted(t / 10 % 2 == 0));
            circuits.tick();
        }
        Circuits.Machine machine = circuits.machines().getFirst();
        assertEquals(Circuits.Verdict.DIFFERS, machine.verdict());
        assertEquals(List.of(new Circuits.Difference(A, "minecraft:observer", "minecraft:air")), machine.differences());
    }

    @Test
    void whatIsNotLoadedIsNotJudged() {
        drawn(A, LAMP.formatted(true));
        world.unload(A);
        Circuits seen = watched(40);
        assertEquals(Circuits.Verdict.UNSEEN, seen.machines().getFirst().verdict());
        assertTrue(!seen.asDrawn());
    }

    @Test
    void aBuildWithNoRedstoneHasNothingToWatch() {
        drawn(A, "minecraft:stone");
        Circuits seen = watched(40);
        assertTrue(seen.machines().isEmpty());
        assertTrue(seen.asDrawn());
    }

    @Test
    void theReportCountsAndNamesTheOnesThatDiffer() {
        drawn(A, LAMP.formatted(true));
        drawn(FAR, LAMP.formatted(true));
        world.set(FAR, LAMP.formatted(false));
        Map<String, Object> told = watched(40).report();
        assertEquals(2, told.get("machines"));
        assertEquals(1, told.get("as_drawn"));
        assertEquals(0, told.get("run"));
        assertEquals(1, told.get("differ"));
        assertEquals(List.of(Map.of("at", List.of(30, 64, 0), "to", List.of(30, 64, 0), "parts", 1, "differ", 1,
                "cells", List.of(Map.of("pos", List.of(30, 64, 0), "drawn", "lit=true", "is", "lit=false")))), told.get("differing"));
    }
}
