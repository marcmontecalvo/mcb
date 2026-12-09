package com.vulpine.mcb.core.reach.drops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What a cancelled task left lying goes to the next watch of the same items near enough to follow it. */
class StraysTest {
    private static final String LOG = "minecraft:oak_log", BIRCH = "minecraft:birch_log";
    private static final Pose AT_TREE = new Pose(4.5, 64, 0.5, 0, 0, true);
    private final List<Drop> there = new ArrayList<>();
    private final Strays strays = new Strays();
    private int despawnTicks = DropView.VANILLA_DESPAWN;

    private static Drop drop(String id, String item, double x, double z) { return new Drop(id, item, 1, x, 64, z, true); }

    private DropView drops() {
        return new DropView() {
            @Override public List<Drop> near(double x, double y, double z, double radius) {
                return there.stream()
                    .filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= radius).toList();
            }

            @Override public int despawnTicks() { return despawnTicks; }
        };
    }

    private DropWatch watch(String... items) {
        return new DropWatch(drops(), List.of(items), null, null, strays);
    }

    @Test
    void aWatchFollowsWhatACancelledOneLeftLying() {
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.look(0, AT_TREE);
        assertEquals(1, first.count());
        first.leaveStrays();
        assertTrue(first.isEmpty());

        var next = watch(LOG);
        assertTrue(next.isEmpty());
        next.look(5, AT_TREE);
        assertEquals(1, next.count());
        assertTrue(strays.isEmpty());
    }

    @Test
    void aDropThatDriftedWhileNobodyLookedIsStillFoundWhereItWentToFromWhereItWasLastSeen() {
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.look(0, AT_TREE);
        first.leaveStrays();
        there.set(0, drop("a", LOG, 22.5, 0.5));
        var next = watch(LOG);
        next.look(10, new Pose(14.5, 64, 0.5, 0, 0, true));
        assertEquals(22.5, next.lying().getFirst().x(), 0.01);
    }

    @Test
    void whatIsFarFromTheBodyWaitsForOneThatComesNear() {
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.look(0, AT_TREE);
        first.leaveStrays();

        var far = watch(LOG);
        far.look(5, new Pose(60.5, 64, 0.5, 0, 0, true));
        assertTrue(far.isEmpty());
        assertFalse(strays.isEmpty());
        far.look(6, AT_TREE);
        assertEquals(1, far.count());
    }

    @Test
    void whatIsOfAnotherItemStaysForAWatchOfThatItem() {
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.look(0, AT_TREE);
        first.leaveStrays();

        var birch = watch(BIRCH);
        birch.look(5, AT_TREE);
        assertTrue(birch.isEmpty());
        assertFalse(strays.isEmpty());
    }

    @Test
    void oneBodyTakesItOnceNotTwo() {
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.look(0, AT_TREE);
        first.leaveStrays();
        var one = watch(LOG);
        var two = watch(LOG);
        one.look(5, AT_TREE);
        two.look(5, AT_TREE);
        assertEquals(1, one.count());
        assertEquals(0, two.count());
    }

    @Test
    void aDropTheCancelledWatchLeftOnPurposeIsNotHandedOver() {
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.look(0, AT_TREE);
        first.leave("a");
        first.look(DropWatch.APPEAR_TICKS + 5, AT_TREE);
        first.leaveStrays();
        assertTrue(strays.isEmpty());
    }

    @Test
    void aBreakWhoseItemHadNotAppearedYetIsWatchedForByTheNext() {
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.leaveStrays();
        there.add(drop("a", LOG, 4.5, 0.5));
        var next = watch(LOG);
        next.look(5, AT_TREE);
        assertEquals(1, next.count());
    }

    @Test
    void aBreakWhoseItemWouldHaveAppearedByNowIsForgotten() {
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.leaveStrays();
        there.add(drop("a", LOG, 4.5, 0.5));
        var next = watch(LOG);
        next.look(DropWatch.APPEAR_TICKS + 5, AT_TREE);
        assertTrue(next.isEmpty());
        assertTrue(strays.isEmpty());
    }

    @Test
    void aWatchWithNoJobToLeaveItToLeavesNothing() {
        var alone = new DropWatch((x, y, z, radius) -> there, List.of(LOG));
        there.add(drop("a", LOG, 6.5, 0.5));
        alone.at(new Cell(4, 64, 0), 0);
        alone.look(0, AT_TREE);
        alone.leaveStrays();
        assertEquals(1, alone.count());
        assertTrue(strays.isEmpty());
    }

    @Test
    void aStrayExpiresAtVanillaDespawnWhenServerMatchesFiveMinutes() {
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 10);
        first.look(10, AT_TREE);
        first.leaveStrays();

        strays.prune(10 + DropView.VANILLA_DESPAWN - 1);
        assertFalse(strays.isEmpty());

        var expired = watch(LOG);
        expired.look(10 + DropView.VANILLA_DESPAWN, AT_TREE);
        assertTrue(expired.isEmpty());
        assertTrue(strays.isEmpty());
    }

    @Test
    void aStrayExpiresSoonerWhenTheServerDespawnTimerIsShorter() {
        despawnTicks = 1200; // 1 minute
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.look(0, AT_TREE);
        first.leaveStrays();

        strays.prune(1199);
        assertFalse(strays.isEmpty());
        strays.prune(1200);
        assertTrue(strays.isEmpty());
    }

    @Test
    void aStrayUsesTheItemsOwnRemainingLifetimeWhenReportedShorter() {
        despawnTicks = 6000;
        there.add(new Drop("a", LOG, 1, 6.5, 64, 0.5, true, 1200));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 100);
        first.look(100, AT_TREE);
        first.leaveStrays();

        strays.prune(1299);
        assertFalse(strays.isEmpty());
        strays.prune(1300);
        assertTrue(strays.isEmpty());
    }

    @Test
    void aLongOrNeverDespawnTimerStillCapsStraysAtFiveMinutesEvenWithPeriodicPrune() {
        for (int setting : new int[] {24000, DropView.NEVER_DESPAWN}) {
            there.clear();
            var pool = new Strays();
            despawnTicks = setting;
            int left = setting == DropView.NEVER_DESPAWN ? Drop.UNLIMITED_LIFETIME : setting;
            there.add(new Drop("a", LOG, 1, 6.5, 64, 0.5, true, left));
            var first = new DropWatch(drops(), List.of(LOG), null, null, pool);
            first.at(new Cell(4, 64, 0), 0);
            first.look(0, AT_TREE);
            first.leaveStrays();

            var world = new MemoryWorld().set(new Cell(6, 64, 0), "minecraft:air");
            for (long t = 1000; t < Strays.MAX_LIFETIME; t += 1000) {
                pool.prune(drops(), world, t);
                assertFalse(pool.isEmpty(), "setting=" + setting + " tick=" + t);
            }
            pool.prune(drops(), world, Strays.MAX_LIFETIME);
            assertTrue(pool.isEmpty(), "setting=" + setting + " must cap at 5 min");
        }
    }

    @Test
    void aStrayPickedUpInALoadedChunkIsPrunedBeforeTimeout() {
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.look(0, AT_TREE);
        first.leaveStrays();

        var world = new MemoryWorld().set(new Cell(6, 64, 0), "minecraft:air");
        there.clear();
        strays.prune(drops(), world, DropWatch.APPEAR_TICKS + 1);
        assertTrue(strays.isEmpty());
    }

    @Test
    void aStrayInAnUnloadedChunkStaysUntilItsExpiry() {
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.look(0, AT_TREE);
        first.leaveStrays();

        var unloaded = new MemoryWorld(); // unset cell reads null
        there.clear();
        strays.prune(drops(), unloaded, 20);
        assertFalse(strays.isEmpty(), "unloaded chunk: do not assume despawned or picked up");
        strays.prune(drops(), unloaded, Strays.MAX_LIFETIME);
        assertTrue(strays.isEmpty(), "expired by timer even while unloaded");
    }

    @Test
    void aDriftedStrayRefreshesItsPositionAcrossPrune() {
        there.add(drop("a", LOG, 6.5, 0.5));
        var first = watch(LOG);
        first.at(new Cell(4, 64, 0), 0);
        first.look(0, AT_TREE);
        first.leaveStrays();

        var world = new MemoryWorld().set(new Cell(6, 64, 0), "minecraft:air").set(new Cell(22, 64, 0), "minecraft:air");
        there.set(0, drop("a", LOG, 22.5, 0.5));
        strays.prune(drops(), world, 10);
        assertFalse(strays.isEmpty());

        var next = watch(LOG);
        next.look(15, new Pose(22.5, 64, 0.5, 0, 0, true));
        assertEquals(1, next.count());
        assertEquals(22.5, next.lying().getFirst().x(), 0.01);
    }
}
