package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What the hub shows its jobs of the ground: not what two bodies are passing between them. */
class JobHubHandoffTest {
    private static final Drop BREAD = new Drop("u1", "minecraft:bread", 4, 5.5, 64, 0.5);
    private static final Drop STONE = new Drop("u2", "minecraft:stone", 1, 5.5, 64, 0.5);

    private final MemoryWorld memory = new MemoryWorld();
    private final WorldFeed feed = new WorldFeed() {
        @Override public String dimension() { return "minecraft:overworld"; }
        @Override public WorldView world() { return memory; }
        @Override public EntityView entities() { return (x, y, z, radius) -> List.of(); }
        @Override public DropView drops() { return (x, y, z, radius) -> List.copyOf(ground); }
        @Override public WorldScan scan() { return WorldScan.over(memory); }
        @Override public Watch watch(Box box, WorldChanges changes) { return () -> { }; }
    };
    private final List<Drop> ground = new java.util.ArrayList<>(List.of(STONE));
    private final JobHub hub = new JobHub();
    private JobContext seen;

    private void start() {
        hub.register("probe", (request, context) -> {
            seen = context;
            return new JobHubTest.TestJob(request.id());
        });
        hub.start(new JobRequest("j1", "probe", Map.of()), feed, List.of(new ScriptedBody("a")));
    }

    @Test
    void aJobDoesNotSeeWhatIsReservedForAHandoff() {
        start();
        hub.handoffs().reserve("t", "r", Set.of("minecraft:bread"), 0.5, 64, 0.5, feed.drops(), 100);
        ground.add(BREAD);
        assertEquals(List.of(STONE), seen.drops().near(5.5, 64, 0.5, 8));
        assertEquals(List.of(STONE, BREAD), seen.drops().withReserved().near(5.5, 64, 0.5, 8));
    }

    @Test
    void aReservationThatNobodyEndedLapsesWithTheHubsClock() {
        start();
        var r = hub.handoffs().reserve("t", "r", Set.of("minecraft:bread"), 0.5, 64, 0.5, feed.drops(), 10);
        ground.add(BREAD);
        hub.tick(10);
        assertEquals(List.of(r), hub.handoffs().live());
        hub.tick(11);
        assertEquals(List.of(), hub.handoffs().live());
        assertEquals(List.of(STONE, BREAD), seen.drops().near(5.5, 64, 0.5, 8));
    }

    @Test
    void theRegistryIsTheHubsOwnAndTheSameEveryTime() {
        assertSame(hub.handoffs(), hub.handoffs());
    }
}
