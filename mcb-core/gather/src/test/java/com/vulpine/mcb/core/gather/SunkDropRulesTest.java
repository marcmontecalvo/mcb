package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** What a sunk drop is, where a body could stand for any drop, and how a kept one is followed. */
class SunkDropRulesTest {
    private static final String WATER = "minecraft:water[level=0]";
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final GatherOps ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));
    private final List<Drop> there = new ArrayList<>();
    private final DropWatch keep = new DropWatch(this::near, List.of(), () -> ReachFixtures.world(rig.world), null);
    private final DropWatch watch = new DropWatch(this::near, List.of(LOG), () -> ReachFixtures.world(rig.world), keep);

    private List<Drop> near(double x, double y, double z, double radius) {
        return there.stream().filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= radius).toList();
    }

    /** Water over x 6..8, z -1..1, from the ground (y 63) down {@code deep} cells, in stone. */
    private void pool(int deep) {
        for (int x = 5; x <= 9; x++) for (int z = -2; z <= 2; z++) for (int y = 62 - deep; y <= 63; y++) {
            boolean inside = x >= 6 && x <= 8 && z >= -1 && z <= 1 && y >= 64 - deep;
            rig.world.set(new Cell(x, y, z), inside ? WATER : STONE);
        }
    }

    private void lies(double x, double y) {
        there.clear();
        there.add(new Drop("log", LOG, 1, x, y, 0.5, false));
        watch.at(new Cell((int) Math.floor(x), (int) Math.floor(y), 0), 0);
        watch.look(0);
    }

    // --- 1: what a craft, hunt or transform fetches sinks like the rest ---

    @Test
    void whatACollectionFromACellFindsSunkIsKeptAndNotWalkedTo() {
        pool(5);
        ops.sunk = new DropWatch(rig.drops(), List.of(), () -> ReachFixtures.world(rig.world), null);
        rig.drops.add(new Drop("log", LOG, 1, 7.5, 59.2, 0.5, true));
        var task = CollectDrops.from(ops, rig.drops(), List.of(LOG), new Cell(7, 59, 0), 1, false, WalkRules.OPEN);
        for (long tick = 1; tick < 60 && task.tick(tick) == Task.Status.RUNNING; tick++) rig.tick();
        assertEquals(0, bot.asked("goTo"), bot.log.toString());
        assertTrue(ops.sunk.sunk("log"), "kept for when it floats up");
    }

    // --- 2: where a body can really be ---

    @Test
    void anAirCellUnderTheSeabedWithNoRoomForABodyIsNoWayToIt() {
        pool(5);
        rig.world.set(new Cell(7, 57, 0), "minecraft:air");
        lies(7.5, 59.2);
        assertTrue(watch.sunk("log"), "the cave is shut: stone over it");
    }

    @Test
    void anAirCellWithNothingUnderItIsNoWayToItEither() {
        pool(5);
        rig.world.set(new Cell(7, 57, 0), "minecraft:air");
        rig.world.set(new Cell(7, 58, 0), "minecraft:air");
        lies(7.5, 59.2);
        assertTrue(watch.sunk("log"), "no floor to stand on, no water to float on");
    }

    @Test
    void unknownCellsAboveTheWaterAreNoSurfaceToSwimTo() {
        pool(5);
        for (int x = 6; x <= 8; x++) for (int z = -1; z <= 1; z++) for (int y = 64; y <= 66; y++) rig.world.unload(new Cell(x, y, z));
        lies(7.5, 63.6);
        assertTrue(watch.sunk("log"), "nothing is known of the air over it");
        assertFalse(watch.has("log"));
    }

    @Test
    void theSurfaceOfKnownWaterIsAWayToIt() {
        pool(5);
        lies(7.5, 63.6);
        assertFalse(watch.sunk("log"));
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

    // --- 3: any height a body can stand at ---

    @Test
    void aDropOnALedgeWellAboveTheBodyIsWalkedTo() {
        pool(5);
        for (int x = 3; x <= 4; x++) for (int y = 64; y <= 69; y++) rig.world.set(new Cell(x, y, 0), STONE);
        ops.sunk = new DropWatch(rig.drops(), List.of(), () -> ReachFixtures.world(rig.world), null);
        rig.drops.add(new Drop("log", LOG, 1, 3.5, 70, 0.5, true));
        var task = CollectDrops.from(ops, rig.drops(), List.of(LOG), new Cell(3, 70, 0), 1, false, WalkRules.OPEN);
        for (long tick = 1; tick < 10 && task.tick(tick) == Task.Status.RUNNING; tick++) rig.tick();
        assertEquals(1, bot.asked("goTo 3,70,0"), bot.log.toString());
    }

    @Test
    void aDropWithNowhereKnownToStandIsLeftNotWalkedTo() {
        pool(5);
        for (int y = 64; y <= 69; y++) rig.world.set(new Cell(3, y, 0), STONE);
        for (int x = 2; x <= 4; x++) for (int z = -1; z <= 1; z++) for (int y = 70; y <= 71; y++) rig.world.unload(new Cell(x, y, z));
        ops.sunk = new DropWatch(rig.drops(), List.of(), () -> ReachFixtures.world(rig.world), null);
        rig.drops.add(new Drop("log", LOG, 1, 3.5, 70, 0.5, true));
        var task = CollectDrops.from(ops, rig.drops(), List.of(LOG), new Cell(3, 70, 0), 1, false, WalkRules.OPEN);
        for (long tick = 1; tick < 10 && task.tick(tick) == Task.Status.RUNNING; tick++) rig.tick();
        assertEquals(0, bot.asked("goTo"), bot.log.toString());
    }

    // --- 4: a kept drop is followed by its uuid, as far as it can have gone since the last look ---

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
        assertFalse(keep.sunk("log"));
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
}
