package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.List;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * How a collection treats what sank and drops at any height. The rules themselves (what sank, where a body can stand,
 * how a kept drop is followed) are {@code reach.drops.DropWatchWaterTest}'s.
 */
class SunkDropRulesTest {
    private static final String WATER = "minecraft:water[level=0]";
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final GatherOps ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));

    /** Water over x 6..8, z -1..1, from the ground (y 63) down {@code deep} cells, in stone. */
    private void pool(int deep) {
        for (int x = 5; x <= 9; x++) for (int z = -2; z <= 2; z++) for (int y = 62 - deep; y <= 63; y++) {
            boolean inside = x >= 6 && x <= 8 && z >= -1 && z <= 1 && y >= 64 - deep;
            rig.world.set(new Cell(x, y, z), inside ? WATER : STONE);
        }
    }

    // --- what a craft, hunt or transform fetches sinks like the rest ---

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

    // --- any height a body can stand at ---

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
}
