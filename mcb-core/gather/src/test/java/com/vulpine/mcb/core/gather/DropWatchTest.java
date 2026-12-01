package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DropWatchTest {
    private static final String LOG = "minecraft:oak_log";
    private final List<Drop> there = new ArrayList<>();
    private final DropWatch watch = new DropWatch((x, y, z, radius) -> there.stream()
        .filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= radius).toList(), List.of(LOG));

    private static Drop log(String id, int count, double x, double y, double z) { return new Drop(id, LOG, count, x, y, z, false); }

    @Test
    void onlyWhatAppearsWhereTheBodyWorkedIsItsOwn() {
        there.add(log("other", 1, 8.5, 64, 0.5));
        there.add(log("mine", 1, 4.5, 64.5, 0.5));
        watch.at(new Cell(4, 64, 0), 0);
        watch.look(1);
        assertEquals(List.of("mine"), watch.lying().stream().map(Drop::uuid).toList());
    }

    @Test
    void oneIsFollowedWhereverItGoes() {
        watch.at(new Cell(4, 64, 0), 0);
        for (int tick = 0; tick <= 60; tick++) {
            there.clear();
            there.add(log("mine", 1, 4.5 + tick * 0.3, 64, 0.5));
            watch.look(tick);
        }
        assertEquals(22.5, watch.lying().getFirst().x(), 0.01);
        assertFalse(watch.settled(watch.lying().getFirst(), 60));
        assertTrue(watch.settled(watch.lying().getFirst(), 80), "carried along for good");
    }

    @Test
    void oneThatBecamePartOfAnotherIsThatOne() {
        there.add(log("mine", 1, 4.5, 64, 0.5));
        watch.at(new Cell(4, 64, 0), 0);
        watch.look(0);
        there.clear();
        there.add(log("pile", 5, 4.9, 64, 0.5));
        watch.look(1);
        assertEquals(5, watch.count());
    }

    @Test
    void oneThatCannotBeHadIsNotSeenAgain() {
        there.add(log("mine", 1, 4.5, 64, 0.5));
        watch.at(new Cell(4, 64, 0), 0);
        watch.look(0);
        watch.leave("mine");
        watch.look(1);
        assertTrue(watch.isEmpty());
    }

    @Test
    void whatIsRejectedStaysSoForAWhileAndOnlyThere() {
        var rejected = new Rejected();
        Cell tree = new Cell(9, 64, 9), here = new Cell(0, 64, 0);
        rejected.add(tree, here, 10);
        assertEquals(Set.of(tree), rejected.at(new Cell(2, 64, 0), 100));
        assertEquals(Set.of(), rejected.at(here, 10 + Rejected.AGAIN_TICKS));
        rejected.add(tree, here, 1000);
        assertEquals(Set.of(), rejected.at(new Cell(6, 64, 0), 1001));
        assertEquals(Set.of(), rejected.at(here, 1002));
    }
}
