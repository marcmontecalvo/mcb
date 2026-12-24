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
                assertEquals(LEVER, trial.turn());
                on = !on;
                since = 0;
                trial.used();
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
        assertEquals(LEVER, trial.turn());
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
                trial.used();
            } else if (t % 10 == 0) drops.clear();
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
}
