package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Planning for a body that flies: every open cell around every edit is somewhere it can hang, so a plan
 * looks around the nearest work only. Planning the whole site at once held the server tick for a minute
 * (crash of 2026-12-22, house-large site prep, three creative bots).
 */
class FlyingBatchTest {
    private static final String STONE = "minecraft:stone";
    private static final String DIRT = "minecraft:dirt";
    private static final Cell FROM = new Cell(0, 67, -2);
    private static final int LIMIT = 8;
    /** Reach checks one plan may cost: well under a tick's worth of rays. */
    private static final long CHECKS = 20_000;

    /** 20 x 20 x 3 of dirt on a stone floor: 1,200 breaks. */
    private static final Box SITE = new Box(new Cell(0, 64, 0), new Cell(19, 66, 19));

    private static MemoryWorld site() {
        return new MemoryWorld().fill(new Box(new Cell(-14, 63, -14), new Cell(34, 63, 34)), STONE).fill(SITE, DIRT);
    }

    private static List<Work> clearing() {
        var out = new ArrayList<Work>();
        for (int x = 0; x < 20; x++) for (int y = 64; y < 67; y++) for (int z = 0; z < 20; z++) out.add(Work.breakAt(new Cell(x, y, z)));
        return out;
    }

    private static Batch batch(MemoryWorld w) {
        return new Batch(ReachFixtures.world(w).flying());
    }

    private static Batch.Plan plan(Batch batch, Cell from, List<Work> works) {
        return batch.plan(from, works, List.of(), Set.of(), Set.of(), SpotRequest.DEFAULT_DROP, LIMIT);
    }

    @Test
    void aPlanOverAWholeSiteCostsABoundedNumberOfChecks() {
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            var batch = batch(site());
            var plan = plan(batch, FROM, clearing());
            assertFalse(plan.spots().isEmpty());
            assertTrue(batch.checks() <= CHECKS, "reach checks: " + batch.checks());
        });
    }

    @Test
    void theFirstSpotWorksCloseToTheBodyAndTakesManyEdits() {
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            var first = plan(batch(site()), FROM, clearing()).spots().get(0);
            assertTrue(first.spot().walk() >= 0 && first.spot().walk() <= 6, "walk " + first.spot().walk());
            assertTrue(first.works().size() >= 8, "works " + first.works().size());
        });
    }

    @Test
    void aPlanThatEndsBeforeItsLimitWithWorkLeftReportsItUnseen() {
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            int limit = 1_000;
            var works = clearing();
            var plan = batch(site()).plan(FROM, works, List.of(), Set.of(), Set.of(), SpotRequest.DEFAULT_DROP, limit);
            int done = plan.spots().stream().mapToInt(s -> s.works().size()).sum();
            assertTrue(plan.spots().size() < limit && done < works.size(), plan.spots().size() + " spots, " + done + " works");
            assertTrue(plan.unseen());
        });
    }

    @Test
    void plansOneAfterAnotherClearTheWholeSite() {
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            var w = site();
            var left = new LinkedHashSet<>(clearing());
            Cell at = FROM;
            for (int round = 0; !left.isEmpty(); round++) {
                assertTrue(round < 300, left.size() + " left after " + round + " plans");
                var spots = plan(batch(w), at, List.copyOf(left)).spots();
                assertFalse(spots.isEmpty(), left.size() + " left and no spot from " + at);
                var next = spots.get(0);
                at = next.spot().stand();
                for (Work done : next.works()) w.set(done.cell(), "minecraft:air");
                assertTrue(left.removeAll(next.works()));
            }
        });
    }

    @Test
    void aNearestBlockWithNoFreeStandDoesNotEndThePlan() {
        var stuck = Work.breakAt(new Cell(0, 66, 0));
        var other = Work.breakAt(new Cell(16, 66, 16));
        var taken = new LinkedHashSet<Cell>();
        for (int x = -7; x <= 7; x++) for (int y = 58; y <= 74; y++) for (int z = -7; z <= 7; z++) taken.add(new Cell(x, y, z));
        var spots = batch(site()).plan(FROM, List.of(stuck, other), List.of(), taken, Set.of(), SpotRequest.DEFAULT_DROP, LIMIT).spots();
        assertEquals(List.of(List.of(other)), spots.stream().map(SpotWork::works).toList());
    }

    @Test
    void aBlockWalledInOnEverySideWaitsForTheOnesAroundIt() {
        var w = site();
        var buried = Work.breakAt(new Cell(5, 65, 5));
        assertTrue(plan(batch(w), FROM, List.of(buried)).spots().isEmpty());
        var over = Work.breakAt(new Cell(5, 66, 5));
        var spots = plan(batch(w), FROM, List.of(buried, over)).spots();
        assertEquals(List.of(over, buried), spots.stream().flatMap(s -> s.works().stream()).toList());
    }

    @Test
    void aFloatingBlockIsPlacedOnceTheOneItHangsOnIsThere() {
        var w = new MemoryWorld().fill(new Box(new Cell(-14, 63, -14), new Cell(14, 63, 14)), STONE);
        var works = new ArrayList<Work>();
        for (int y = 72; y >= 64; y--) works.add(Work.place(new Cell(4, y, 4), STONE));
        var plan = plan(batch(w), new Cell(0, 64, 0), works);
        var done = plan.spots().stream().flatMap(s -> s.works().stream()).map(Work::cell).map(Cell::y).toList();
        assertEquals(List.of(64, 65, 66, 67, 68, 69, 70, 71, 72), done);
        assertFalse(plan.unseen(), "everything was planned");
    }

    @Test
    void takenAndSharedCellsAreNoSpots() {
        var works = List.of(Work.breakAt(new Cell(0, 66, 0)));
        var free = plan(batch(site()), FROM, works).spots().get(0).spot().stand();
        var other = batch(site()).plan(FROM, works, List.of(), Set.of(free), Set.of(), SpotRequest.DEFAULT_DROP, LIMIT).spots().get(0).spot().stand();
        assertFalse(free.equals(other));
    }

    @Test
    void ridersComeAlongButNeverMakeASpot() {
        var rider = Work.breakAt(new Cell(1, 66, 0));
        var far = Work.breakAt(new Cell(18, 66, 18));
        var pending = List.of(Work.breakAt(new Cell(0, 66, 0)));
        var plan = batch(site()).plan(FROM, pending, List.of(rider, far), Set.of(), Set.of(), SpotRequest.DEFAULT_DROP, LIMIT);
        assertEquals(1, plan.spots().size());
        assertEquals(Set.of(pending.get(0), rider), Set.copyOf(plan.spots().get(0).works()));
    }
}
