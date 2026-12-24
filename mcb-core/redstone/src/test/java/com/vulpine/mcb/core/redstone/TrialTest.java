package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TrialTest {
    private static final Cell ORIGIN = new Cell(0, 64, 0), LEVER = new Cell(0, 65, 0), LAMP = new Cell(4, 65, 0);
    private final MemoryWorld world = new MemoryWorld();
    private final List<Drop> drops = new ArrayList<>();

    private Trial trial(String id) {
        return new Trial(Devices.get(id), Devices.get(id).at(ORIGIN, 0, false), world, (x, y, z, r) -> List.copyOf(drops));
    }

    private void lamp(boolean lit) {
        world.set(LAMP, "minecraft:redstone_lamp[lit=" + lit + "]");
    }

    /** Runs the clock's trial against a lamp that blinks every {@code every} ticks while the lever is on. */
    private Trial blinking(int every, boolean stops) {
        lamp(false);
        Trial trial = trial("repeater_clock");
        boolean on = false;
        for (int t = 0, since = 0; !trial.over() && t < 2_000; t++) {
            if (trial.turn() != null) {
                assertEquals(LEVER, trial.turn().cell());
                on = !on;
                since = 0;
                trial.done(Map.of());
            }
            if (on) lamp(++since / every % 2 == 1);
            else if (stops) lamp(false);
            trial.tick();
        }
        assertTrue(trial.over());
        return trial;
    }

    @Test
    void aClockThatBlinksAndStopsWorks() {
        Trial trial = blinking(18, true);
        assertTrue(trial.works(), trial.why());
        assertEquals("", trial.why());
        assertEquals(3, trial.report().size());
        assertTrue(trial.report().get(1).get("saw").toString().contains("turned 11 times, every 18 ticks"), trial.report().toString());
    }

    @Test
    void aLampThatStaysDarkDoesNotWorkAndTheTrialEndsThere() {
        Trial trial = blinking(10_000, true);
        assertFalse(trial.works());
        assertEquals(2, trial.report().size());
        assertTrue(trial.why().startsWith("on, it blinks: lamp lit turned 0 times"), trial.why());
    }

    @Test
    void aWrongBeatDoesNotWork() {
        assertTrue(blinking(30, true).why().contains("turned"));
    }

    @Test
    void oneThatCannotBeStoppedDoesNotWork() {
        lamp(false);
        Trial trial = blinking(17, false);
        assertTrue(trial.why().startsWith("off again"), trial.why());
    }

    @Test
    void nothingIsJudgedBeforeTheSwitchIsUsed() {
        lamp(false);
        Trial trial = trial("repeater_clock");
        assertNull(trial.turn());
        for (int t = 0; t < 1_000; t++) trial.tick();
        assertEquals(LEVER, trial.turn().cell());
        assertFalse(trial.over());
        assertEquals(1, trial.report().size());
    }

    @Test
    void aLeverThatMovedCountsAsUsed() {
        lamp(false);
        world.set(LEVER, "minecraft:lever[face=floor,facing=north,powered=false]");
        Trial trial = trial("repeater_clock");
        for (int t = 0; t < 60; t++) trial.tick();
        assertFalse(trial.moved());
        world.set(LEVER, "minecraft:lever[face=floor,facing=north,powered=true]");
        trial.tick();
        assertTrue(trial.moved());
    }

    @Test
    void whatIsThrownOutIsCountedThoughSomebodyPicksItUp() {
        Trial trial = trial("button_dispenser");
        for (int t = 0; !trial.over() && t < 1_000; t++) {
            if (trial.turn() != null) {
                drops.add(new Drop("u" + t, "minecraft:bread", 1, 3.5, 65, 1.5));
                trial.done(Map.of());
            } else if (t % 10 == 0) drops.clear();
            trial.tick();
        }
        assertTrue(trial.works(), trial.why());
    }

    @Test
    void aLoafThatRollsOutOfSightAndBackIsStillOneLoaf() {
        Trial trial = trial("button_dispenser");
        Drop loaf = null;
        for (int t = 0; !trial.over() && t < 1_000; t++) {
            if (trial.turn() != null) {
                loaf = new Drop("u" + t, "minecraft:bread", 1, 3.5, 65, 1.5);
                trial.done(Map.of());
            }
            drops.clear();
            if (loaf != null && t % 3 != 0) drops.add(loaf);
            trial.tick();
        }
        assertTrue(trial.works(), trial.why());
    }

    @Test
    void anUnloadedPartIsNotTakenForAnything() {
        world.unload(LAMP);
        Trial trial = trial("repeater_clock");
        for (int t = 0; t < 100; t++) trial.tick();
        assertTrue(trial.why().contains("not loaded"), trial.why());
    }

    /** Runs the sorter's trial; at its end the chests hold what is given, in the order they are looked into. */
    private Trial sorting(List<Map<String, Integer>> chests) {
        Trial trial = trial("item_sorter");
        int looked = 0;
        List<Trial.Act> acts = new ArrayList<>();
        for (int t = 0; !trial.over() && t < 2_000; t++) {
            Trial.Turn turn = trial.turn();
            if (turn != null) {
                acts.add(turn.act());
                trial.done(turn.act() == Trial.Act.LOOK ? chests.get(looked++) : Map.of());
            }
            trial.tick();
        }
        assertEquals(Trial.Act.PUT, acts.get(2));
        return trial;
    }

    /** The farm: its piston moves once at tick 500, and its chest then holds {@code canes}. */
    private Trial farming(int canes) {
        Cell piston = new Cell(2, 67, 3);
        world.set(piston, "minecraft:piston[extended=false,facing=north]");
        for (int x = 1; x <= 3; x++) world.set(new Cell(x, 66, 2), "minecraft:sugar_cane[age=0]");
        Trial trial = trial("sugar_cane_farm");
        int t = 0;
        for (; !trial.over() && t < 5_000; t++) {
            world.set(piston, "minecraft:piston[extended=" + (t == 500) + ",facing=north]");
            if (trial.turn() != null) trial.done(t > 500 ? Map.of("minecraft:sugar_cane", canes) : Map.of());
            trial.tick();
        }
        assertTrue(t < 700, "it does not wait on once it has happened");
        return trial;
    }

    @Test
    void aSlowStepEndsOnceItHasHappened() {
        assertTrue(farming(3).works());
        assertTrue(farming(1).why().contains("chest holds {minecraft:sugar_cane=1}, not at least {minecraft:sugar_cane=2}"));
    }

    @Test
    void whatIsInTheChestsAtTheEndTellsWhetherItSorts() {
        Map<String, Integer> none = Map.of(), rest = Map.of("minecraft:cobblestone", 20, "minecraft:dirt", 7);
        Map<String, Integer> more = Map.of("minecraft:cobblestone", 20, "minecraft:dirt", 7, "minecraft:sand", 9);
        assertTrue(sorting(List.of(none, none, Map.of("minecraft:iron_ingot", 17), rest, none, Map.of("minecraft:iron_ingot", 25), more, none)).works());
        Trial leaky = sorting(List.of(none, none, Map.of("minecraft:iron_ingot", 16), rest, none));
        assertTrue(leaky.why().contains("sorted holds {minecraft:iron_ingot=16}, not {minecraft:iron_ingot=17}"), leaky.why());
    }
}
