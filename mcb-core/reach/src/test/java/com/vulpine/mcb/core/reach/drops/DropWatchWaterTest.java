package com.vulpine.mcb.core.reach.drops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What a sunk drop is, where a body could be to pick any drop up, and how what sank is kept and handed on. */
class DropWatchWaterTest {
    private static final String LOG = "minecraft:oak_log", STONE = "minecraft:stone", WATER = "minecraft:water[level=0]";
    private final MemoryWorld world = new MemoryWorld();
    private final List<Drop> there = new ArrayList<>();
    private final DropWatch keep = new DropWatch(this::near, List.of(), () -> ReachFixtures.world(world), null);
    private final DropWatch watch = new DropWatch(this::near, List.of(LOG), () -> ReachFixtures.world(world), keep);

    private List<Drop> near(double x, double y, double z, double radius) {
        return there.stream().filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= radius).toList();
    }

    /** Water over x 6..8, z -1..1, from the ground (y 63) down {@code deep} cells, in stone. */
    private void pool(int deep) {
        for (int x = 5; x <= 9; x++) for (int z = -2; z <= 2; z++) for (int y = 62 - deep; y <= 63; y++) {
            boolean inside = x >= 6 && x <= 8 && z >= -1 && z <= 1 && y >= 64 - deep;
            world.set(new Cell(x, y, z), inside ? WATER : STONE);
        }
    }

    private void lies(double x, double y) {
        there.clear();
        there.add(new Drop("log", LOG, 1, x, y, 0.5, false));
        watch.at(new Cell((int) Math.floor(x), (int) Math.floor(y), 0), 0);
        watch.look(0);
    }

    // --- what sank ---

    @Test
    void oneOnTheBedOfDeepWaterSankAndIsKeptNotOffered() {
        pool(5);
        lies(7.5, 59.2);
        assertTrue(watch.sunk("log"));
        assertFalse(watch.has("log"), "no body is sent under water for it");
        assertTrue(watch.lying().isEmpty());
        assertEquals(0, watch.count());
        assertTrue(keep.sunk("log"), "handed to the watch that keeps what sank");
    }

    @Test
    void anAirCellUnderTheSeabedWithNoRoomForABodyIsNoWayToIt() {
        pool(5);
        world.set(new Cell(7, 57, 0), "minecraft:air");
        lies(7.5, 59.2);
        assertTrue(watch.sunk("log"), "the cave is shut: stone over it");
    }

    @Test
    void anAirCellWithNothingUnderItIsNoWayToItEither() {
        pool(5);
        world.set(new Cell(7, 57, 0), "minecraft:air");
        world.set(new Cell(7, 58, 0), "minecraft:air");
        lies(7.5, 59.2);
        assertTrue(watch.sunk("log"), "no floor to stand on, no water to float on");
    }

    @Test
    void unknownCellsAboveTheWaterAreNoSurfaceToSwimTo() {
        pool(5);
        for (int x = 6; x <= 8; x++) for (int z = -1; z <= 1; z++) for (int y = 64; y <= 66; y++) world.unload(new Cell(x, y, z));
        lies(7.5, 63.6);
        assertTrue(watch.sunk("log"), "nothing is known of the air over it");
        assertFalse(watch.has("log"));
    }

    // --- where a body can be to pick it up ---

    @Test
    void theSurfaceOfKnownWaterIsAWayToIt() {
        pool(5);
        lies(7.5, 63.6);
        assertFalse(watch.sunk("log"));
        assertTrue(watch.standable(watch.lying().getFirst()));
        var stands = watch.stands(watch.lying().getFirst());
        assertTrue(stands.contains(new Cell(7, 63, 0)), stands.toString());
        assertTrue(stands.contains(new Cell(7, 64, 0)), stands.toString());
    }

    @Test
    void noStandIsInsideStoneOrUnderWater() {
        pool(5);
        lies(6.5, 63.6);
        var stands = watch.stands(watch.lying().getFirst());
        assertFalse(stands.isEmpty());
        assertFalse(stands.contains(new Cell(5, 63, 0)), "stone: " + stands);
        assertFalse(stands.contains(new Cell(6, 62, 0)), "under water: " + stands);
        assertTrue(stands.contains(new Cell(5, 64, 0)), "on the rim: " + stands);
    }

    @Test
    void withNoPlaceKnownToStandEveryPickUpCellIsLeftToTheWalk() {
        for (int x = 2; x <= 4; x++) for (int z = -1; z <= 1; z++) for (int y = 68; y <= 72; y++) world.unload(new Cell(x, y, z));
        there.add(new Drop("log", LOG, 1, 3.5, 70, 0.5, true));
        watch.at(new Cell(3, 70, 0), 0);
        watch.look(0);
        Drop drop = watch.lying().getFirst();
        assertFalse(watch.standable(drop), "nothing known around it");
        assertEquals(DropWatch.around(drop), watch.stands(drop));
    }

    @Test
    void aWatchWithNoWorldSinksNothingAndKnowsNoStandToBeWrong() {
        var blind = new DropWatch(this::near, List.of(LOG));
        there.add(new Drop("log", LOG, 1, 7.5, 59.2, 0.5, true));
        blind.at(new Cell(7, 59, 0), 0);
        blind.look(0);
        Drop drop = blind.lying().getFirst();
        assertFalse(blind.sunk("log"));
        assertTrue(blind.standable(drop));
        assertEquals(DropWatch.around(drop), blind.stands(drop));
    }

    // --- a kept drop is followed by its uuid, as far as it can have gone since the last look ---

    @Test
    void aKeptDropThatDriftedFarBetweenTwoLooksIsStillFollowed() {
        pool(5);
        lies(7.5, 59.2);
        keep.look(0);
        assertTrue(keep.sunk("log"));
        there.clear();
        // 20 ticks between two looks: an item can fall some 39 blocks in that time.
        there.add(new Drop("log", LOG, 1, 44.5, 64, 0.5, true));
        watch.look(20);
        keep.look(20);
        assertEquals(44.5, keep.lying().getFirst().x(), 0.01);
        assertFalse(keep.sunk("log"), "floated up and drifted ashore: to be had");
    }

    @Test
    void aKeptDropFurtherOffThanItCanHaveGoneSinceTheLastLookIsNotChasedAcrossTheWorld() {
        pool(5);
        lies(7.5, 59.2);
        keep.look(0);
        there.clear();
        there.add(new Drop("log", LOG, 1, 47.5, 64, 0.5, true));
        keep.look(1);
        assertTrue(keep.isEmpty());
    }

    @Test
    void aKeptDropThatIsGoneIsForgotten() {
        pool(5);
        lies(7.5, 59.2);
        keep.look(0);
        there.clear();
        keep.look(1);
        assertTrue(keep.isEmpty());
    }

    @Test
    void aKeptDropThatWasLeftIsNotFollowedAgain() {
        pool(5);
        keep.leave("log");
        lies(7.5, 59.2);
        assertTrue(keep.isEmpty(), "it was given up on: a sinking does not bring it back");
    }

    // --- what sank goes with the body that keeps it, and to the job when that body leaves ---

    @Test
    void aSharedWatchOfOneCellHandsWhatSankToTheKeeper() {
        pool(5);
        var strays = new Strays();
        var cell = keep.sharing(this::near, List.of(LOG), strays);
        there.add(new Drop("log", LOG, 1, 7.5, 59.2, 0.5, true));
        cell.at(new Cell(7, 59, 0), 0);
        cell.look(0, new Pose(4.5, 64, 0.5, 0, 0, true));
        assertTrue(cell.sunk("log"));
        assertTrue(keep.sunk("log"), "the keeper follows it from here on");
        cell.leaveStrays();
        var left = new ArrayList<String>();
        var cells = new ArrayList<Cell>();
        strays.take(List.of(LOG), c -> true, 1, new Strays.Taker() {
            @Override public void drop(Drop drop, long seen) { left.add(drop.uuid()); }
            @Override public void origin(Cell at, long until) { cells.add(at); }
        });
        assertTrue(left.isEmpty(), "what sank is already with the keeper, not left to the job: " + left);
        assertEquals(List.of(new Cell(7, 59, 0)), cells, "the cell it worked may still drop more: that is the job's");
    }

    @Test
    void whenTheKeeperLeavesTheJobWhatSankIsLeftToTheJobToo() {
        pool(5);
        lies(7.5, 59.2);
        assertTrue(keep.sunk("log"));
        var strays = new Strays();
        keep.leaveAll(strays);
        assertTrue(keep.isEmpty());
        assertFalse(strays.isEmpty(), "the job holds it for whoever works near it next");

        there.clear();
        there.add(new Drop("log", LOG, 1, 6.5, 64, 0.5, true));
        var next = new DropWatch(this::near, List.of(LOG), () -> ReachFixtures.world(world), null, strays);
        next.look(5, new Pose(5.5, 64, 0.5, 0, 0, true));
        assertEquals(1, next.count(), "floated up by the next body: picked up");
        assertTrue(strays.isEmpty());
    }
}
