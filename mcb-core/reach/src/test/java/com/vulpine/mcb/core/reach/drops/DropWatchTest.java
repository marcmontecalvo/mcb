package com.vulpine.mcb.core.reach.drops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DropWatchTest {
    private static final String LOG = "minecraft:oak_log";
    private final List<Drop> there = new ArrayList<>();
    private final DropWatch watch = new DropWatch((x, y, z, radius) -> there.stream()
        .filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= radius).toList(), List.of(LOG));

    private static Drop log(String id, int count, double x, double y, double z) { return new Drop(id, LOG, count, x, y, z, false); }

    /** The radius of every search the watch made, in order. */
    private final List<Double> searched = new ArrayList<>();
    private final DropWatch counted = new DropWatch((x, y, z, radius) -> {
        searched.add(radius);
        return there.stream().filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= radius).toList();
    }, List.of(LOG));

    private double widest() { return searched.stream().mapToDouble(Double::doubleValue).max().orElse(0); }

    /** One log seen lying at tick 0 at (4.5, 64, 0.5), whose searches are not counted yet. */
    private void lying() {
        there.add(log("mine", 1, 4.5, 64, 0.5));
        counted.at(new Cell(4, 64, 0), 0);
        counted.look(0);
        searched.clear();
    }

    /** One log that reports {@code lifetime} seen lying at {@code tick}. */
    private Drop seen(int lifetime, long tick) {
        there.add(new Drop("mine", LOG, 1, 4.5, 64, 0.5, true, lifetime));
        watch.at(new Cell(4, 64, 0), tick);
        watch.look(tick);
        return watch.lying().getFirst();
    }

    @Test
    void aDropHasTheLifetimeItReportedLessTheTicksSinceItWasSeen() {
        Drop drop = seen(1000, 0);
        assertEquals(1000, watch.ticksLeft(drop, 0));
        assertEquals(700, watch.ticksLeft(drop, 300));
    }

    @Test
    void aDropThatReportedNoLifetimeHasTheServersFromWhenItWasFirstSeen() {
        Drop drop = seen(Drop.UNKNOWN_LIFETIME, 100);
        watch.look(2000);
        assertEquals(DropView.VANILLA_DESPAWN - 2900, watch.ticksLeft(drop, 3000));
    }

    @Test
    void aDropThatNeverDespawnsAndOneNotFollowedHaveNoEnd() {
        Drop drop = seen(Drop.UNLIMITED_LIFETIME, 0);
        assertEquals(Long.MAX_VALUE, watch.ticksLeft(drop, 50_000));
        assertEquals(Long.MAX_VALUE, watch.ticksLeft(log("other", 1, 0.5, 64, 0.5), 0));
    }

    @Test
    void aDropThatVanishedIsNotSearchedForAcrossTheLoadedWorld() {
        lying();
        there.clear();
        counted.look(1);
        assertTrue(counted.isEmpty());
        assertTrue(widest() <= 10, "searched out to " + widest());
    }

    @Test
    void aDropThatDriftedBetweenTwoLooksIsStillFound() {
        lying();
        there.set(0, log("mine", 1, 10.5, 64, 0.5));
        counted.look(1);
        assertEquals(10.5, counted.lying().getFirst().x(), 0.01);
        assertTrue(widest() <= 10, "searched out to " + widest());
    }

    @Test
    void aDropThatDriftedAcrossManyTicksWithoutALookIsFoundWithinWhatItCanTravel() {
        lying();
        // 20 ticks unseen: an item falls at most 1.96 blocks a tick, so up to about 40 blocks away is possible.
        there.set(0, log("mine", 1, 34.5, 64, 0.5));
        counted.look(20);
        assertEquals(34.5, counted.lying().getFirst().x(), 0.01);
        assertTrue(widest() <= 41, "searched out to " + widest());
    }

    @Test
    void aDropFurtherOffThanItCouldHaveGoneIsNotSearchedOutTo() {
        lying();
        there.set(0, log("mine", 1, 500.5, 64, 0.5));
        counted.look(1);
        assertTrue(counted.isEmpty());
        assertTrue(widest() <= 10, "searched out to " + widest());
    }

    @Test
    void aDropTheBodyStoodAtWhenItVanishedWasPickedUpAndIsNotSearchedFor() {
        lying();
        there.clear();
        // A long gap since the last look would allow a wide search; a pick-up needs none.
        counted.look(100, new Pose(4.5, 64, 0.5, 0, 0, true));
        assertTrue(counted.isEmpty());
        assertTrue(widest() <= 10, "searched out to " + widest());
    }

    @Test
    void aDropOutOfTheBodysReachThatVanishedAfterALongGapIsSearchedForOutToWhatItCouldHaveTravelled() {
        lying();
        there.clear();
        counted.look(100, new Pose(40.5, 64, 0.5, 0, 0, true));
        assertTrue(counted.isEmpty());
        assertEquals(196, widest(), 0.01);
    }

    @Test
    void aRememberedDropLastSeenFallingIsForgottenNotWaitedOn() {
        there.add(log("ghost", 1, 3.5, 67, 0.5));
        watch.at(new Cell(3, 67, 0), 0);
        watch.look(0);
        assertFalse(watch.lying().isEmpty());
        assertFalse(watch.settled(watch.lying().getFirst(), 0), "still falling");
        there.clear();
        watch.look(1, new Pose(0.5, 64, 0.5, 0, 0, true));
        assertTrue(watch.isEmpty());
        assertEquals(0, watch.count());
        assertFalse(watch.has("ghost"));
    }

    @Test
    void aDropThatLandsEndsTheWait() {
        there.add(log("mine", 1, 4.5, 66, 0.5));
        watch.at(new Cell(4, 66, 0), 0);
        watch.look(0);
        assertFalse(watch.settled(watch.lying().getFirst(), 0), "falling: still waited on");
        there.set(0, new Drop("mine", LOG, 1, 4.5, 64, 0.5, true));
        watch.look(1);
        assertTrue(watch.settled(watch.lying().getFirst(), 1), "landed: the wait is over");
    }

    @Test
    void oneThatMergedIntoAnotherStackIsFoundWithoutAWiderSearch() {
        lying();
        there.set(0, log("pile", 5, 4.9, 64, 0.5));
        counted.look(1);
        assertEquals(5, counted.count());
        assertTrue(widest() <= 10, "searched out to " + widest());
    }

    @Test
    void onlyWhatAppearsWhereTheBodyWorkedIsItsOwn() {
        there.add(log("other", 1, 8.5, 64, 0.5));
        there.add(log("mine", 1, 4.5, 64.5, 0.5));
        watch.at(new Cell(4, 64, 0), 0);
        watch.look(1);
        assertEquals(List.of("mine"), watch.lying().stream().map(Drop::uuid).toList());
    }

    @Test
    void anItemToldOfWithItsCellIsFollowedFromThereOn() {
        there.add(new Drop("rail", "minecraft:detector_rail", 1, 4.5, 64.5, 0.5, false));
        watch.at(new Cell(4, 64, 0), 0);
        watch.look(1);
        assertTrue(watch.lying().isEmpty(), "not one of the watched items");
        watch.at(new Cell(4, 64, 0), 2, List.of("minecraft:detector_rail"));
        watch.look(3);
        assertEquals(List.of("rail"), watch.lying().stream().map(Drop::uuid).toList());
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
    void whatWasToldOfIsExpectedUntilItsTimeToAppearIsOver() {
        assertFalse(watch.expecting());
        watch.at(new Cell(4, 64, 0), 0);
        watch.look(0);
        assertTrue(watch.expecting(), "nothing has appeared yet, but may");
        watch.look(DropWatch.APPEAR_TICKS);
        assertTrue(watch.expecting());
        watch.look(DropWatch.APPEAR_TICKS + 1);
        assertFalse(watch.expecting(), "nothing came of it");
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
}
