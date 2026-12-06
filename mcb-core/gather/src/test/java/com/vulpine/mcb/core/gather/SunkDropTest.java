package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** oak_log_two: a log fell into deep water, sank, and the body asked for walks to it while only a diver could have it. */
class SunkDropTest {
    private static final String WATER = "minecraft:water[level=0]", SAND = "minecraft:sand";
    /** The log behind the pool's rim: thrown two on, its item falls into the pool, near enough to be its own. */
    private static final int BY_POOL = 4;
    private static final double[] SINKS = {63.4, 62.0, 60.6, 59.2};
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);

    /** Water over x 6..8, z -1..1, from the ground (y 63) down {@code deep} cells, in stone. */
    private void pool(int deep) {
        for (int x = 5; x <= 9; x++) for (int z = -2; z <= 2; z++) for (int y = 62 - deep; y <= 63; y++) {
            boolean inside = x >= 6 && x <= 8 && z >= -1 && z <= 1 && y >= 64 - deep;
            rig.world.set(new Cell(x, y, z), inside ? WATER : STONE);
        }
    }

    private List<String> poolWalks() {
        return bot.log.stream().filter(l -> l.startsWith("goTo ")).filter(l -> {
            var at = l.substring("goTo ".length()).split(",");
            if (at.length != 3) return false;
            int x = Integer.parseInt(at[0]), z = Integer.parseInt(at[2]);
            return x >= 5 && x <= 9 && z >= -2 && z <= 2;
        }).toList();
    }

    /** Walks to a cell under the surface. */
    private List<String> submergedWalks() {
        return poolWalks().stream().filter(l -> Integer.parseInt(l.split(",")[1]) < 63).toList();
    }

    // --- the watch ---

    private final List<Drop> there = new ArrayList<>();
    private final DropWatch keep = new DropWatch(this::near, List.of(), () -> ReachFixtures.world(rig.world), null);
    private final DropWatch watch = new DropWatch(this::near, List.of(LOG), () -> ReachFixtures.world(rig.world), keep);

    private List<Drop> near(double x, double y, double z, double radius) {
        return there.stream().filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= radius).toList();
    }

    private void lies(double y) {
        there.clear();
        there.add(new Drop("log", LOG, 1, 7.5, y, 0.5, false));
    }

    @Test
    void aLogOnTheBottomOfDeepWaterIsNotThereToHaveButIsKept() {
        pool(5);
        lies(59.2);
        watch.at(new Cell(7, 60, 0), 0);
        watch.look(0);
        assertEquals(List.of(), watch.lying());
        assertEquals(0, watch.count());
        assertFalse(watch.has("log"));
        assertFalse(watch.isEmpty(), "it appeared");
        assertTrue(watch.sunk("log"));
        keep.look(0);
        assertEquals(List.of(), keep.lying(), "kept, not yet to have");
        assertTrue(keep.sunk("log"));
    }

    @Test
    void waterPlantsAreWaterToo() {
        pool(5);
        rig.world.set(new Cell(7, 59, 0), "minecraft:seagrass");
        lies(59.2);
        watch.at(new Cell(7, 60, 0), 0);
        watch.look(0);
        assertTrue(watch.sunk("log"));
    }

    @Test
    void oneThatFloatedUpIsThereAgainFromTheSurfaceOnly() {
        pool(5);
        lies(59.2);
        watch.at(new Cell(7, 60, 0), 0);
        watch.look(0);
        lies(63.6);
        watch.look(1);
        keep.look(1);
        assertEquals(1, watch.count());
        assertEquals(1, keep.lying().size());
        var stands = watch.stands(watch.lying().getFirst());
        assertTrue(stands.contains(new Cell(7, 63, 0)), stands.toString());
        assertTrue(stands.contains(new Cell(7, 64, 0)), stands.toString());
        assertFalse(stands.contains(new Cell(7, 62, 0)), "under water: " + stands);
    }

    @Test
    void oneInShallowWaterIsThereToHave() {
        pool(1);
        lies(63.1);
        watch.at(new Cell(7, 63, 0), 0);
        watch.look(0);
        assertEquals(1, watch.count());
        assertFalse(watch.sunk("log"));
        var stands = watch.stands(watch.lying().getFirst());
        assertTrue(stands.contains(new Cell(7, 63, 0)), stands.toString());
        assertFalse(stands.contains(new Cell(7, 62, 0)), "inside stone: " + stands);
    }

    // --- the body ---

    private void lieAt(String id, double x, double y) {
        rig.drops.removeIf(d -> d.uuid().equals(id));
        rig.drops.add(new Drop(id, LOG, 1, x, y, 0.5, false));
    }

    /** The log by the pool is cut; its item is thrown over the water and falls through {@code path}, a cell a tick. */
    private String cutIntoPool(double... path) {
        bot.throwDrops = 2;
        bot.falling = true;
        rig.until(() -> bot.asked("break " + BY_POOL + ",64,0") > 0 && !rig.drops.isEmpty());
        String id = rig.drops.getFirst().uuid();
        rig.tick();
        for (double y : path) {
            lieAt(id, 6.5, y);
            rig.tick();
        }
        return id;
    }

    @Test
    void theBodyLeavesASunkLogAndTakesTheNextBlock() {
        pool(5);
        rig.put(BY_POOL, 64, 0, LOG).put(-6, 64, 0, LOG).put(0, 64, -7, LOG);
        rig.start(Map.of("want", Map.of(LOG, 2), "explore_cap", 0));
        cutIntoPool(SINKS);
        assertEquals("done", rig.run(3000).stop(), bot.log.toString());
        assertEquals(2, bot.count(LOG));
        assertEquals(3, bot.asked("break"), bot.log.toString());
        assertEquals(List.of(), poolWalks());
        assertEquals(1, rig.drops.stream().filter(d -> d.y() == 59.2).count(), "still down there: " + rig.drops);
    }

    @Test
    void aLogInShallowWaterIsCollectedAsEver() {
        pool(1);
        rig.put(BY_POOL, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 1), "explore_cap", 0));
        cutIntoPool(63.1);
        assertEquals("done", rig.run(1000).stop(), bot.log.toString());
        assertEquals(1, bot.count(LOG));
        assertEquals(List.of(), rig.drops);
        assertFalse(poolWalks().isEmpty(), bot.log.toString());
    }

    /** The log sinks, the body does other work meanwhile, and the log comes up while the body is still short of it. */
    private void sinkThenFloat(int sandX) {
        pool(5);
        rig.put(BY_POOL, 64, 0, LOG).put(sandX, 64, 0, SAND);
        var want = new LinkedHashMap<String, Integer>();
        want.put(LOG, 1);
        want.put(SAND, 1);
        rig.start(Map.of("want", want, "explore_cap", 0, "starter_tools", false));
        String log = cutIntoPool(SINKS);
        bot.breakTicks = 40;
        rig.run(30);
        assertEquals(List.of(), poolWalks(), "sunk");
        rig.until(() -> bot.asked("break " + sandX + ",64,0") > 0);
        lieAt(log, 7.5, 63.6);
    }

    @Test
    void aSunkLogThatFloatsUpIsFetchedWhileStillShort() {
        sinkThenFloat(-6);
        assertEquals("done", rig.run(2000).stop(), bot.log.toString());
        assertEquals(1, bot.count(LOG));
        assertEquals(1, bot.count(SAND));
        assertEquals(List.of(), rig.drops);
        assertFalse(poolWalks().isEmpty(), bot.log.toString());
        assertEquals(List.of(), submergedWalks(), "only to the surface");
    }

    /** What sank for a body is the job's when it leaves: the next body to work near it fetches it when it floats up. */
    @Test
    void aLogThatSankForABodyThatLeftIsFetchedByTheNextWhenItFloatsUp() {
        pool(5);
        rig.put(BY_POOL, 64, 0, LOG).put(-6, 64, 0, LOG);
        rig.start(Map.of("want", Map.of(LOG, 2), "explore_cap", 0));
        String log = cutIntoPool(SINKS);
        var other = rig.body("other", -2, 0);
        other.breakTicks = 40;
        rig.hub.join("g", other);
        rig.hub.leave("g", "bot");
        rig.until(() -> other.asked("break -6,64,0") > 0);
        lieAt(log, 7.5, 63.6);
        assertEquals("done", rig.run(3000).stop(), other.log.toString());
        assertEquals(2, other.count(LOG), other.log.toString());
        assertEquals(List.of(), rig.drops);
    }

    @Test
    void aKeptLogFarFromTheBodyIsLeft() {
        sinkThenFloat(-12);
        rig.run(2000);
        assertEquals(0, bot.count(LOG), bot.log.toString());
        assertEquals(1, bot.count(SAND));
        assertEquals(List.of(), poolWalks());
    }
}
