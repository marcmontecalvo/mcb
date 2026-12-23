package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Job kinds registered by name, what a factory is given, and what the hub keeps of finished jobs. */
class JobHubKindsTest {
    private static final Box BOX = new Box(new Cell(0, 60, 0), new Cell(5, 70, 5));
    private static final Entity COW = new Entity("u1", "minecraft:cow", 1.5, 64, 1.5, .9, 1.4, null, false, false);
    private static final Drop BEEF = new Drop("u2", "minecraft:beef", 2, 1.5, 64, 1.5);

    /** A world feed that records which boxes are watched now. */
    private static final class Feed implements WorldFeed {
        final MemoryWorld world = new MemoryWorld();
        final List<Box> open = new ArrayList<>();
        final List<Box> held = new ArrayList<>();
        final String dimension;

        Feed(String dimension) { this.dimension = dimension; }

        @Override public String dimension() { return dimension; }
        @Override public WorldView world() { return world; }
        @Override public EntityView entities() { return (x, y, z, radius) -> List.of(COW); }
        @Override public DropView drops() { return (x, y, z, radius) -> List.of(BEEF); }
        @Override public WorldScan scan() { return WorldScan.over(world); }

        @Override
        public Watch watch(Box box, WorldChanges changes) {
            open.add(box);
            return () -> open.remove(box);
        }

        @Override
        public Watch hold(Box box) {
            held.add(box);
            return () -> held.remove(box);
        }
    }

    static WorldFeed feed(String dimension) { return new Feed(dimension); }

    private final JobHub hub = new JobHub();
    private static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";
    private final Feed feed = new Feed(OVERWORLD);
    private final ScriptedBody a = new ScriptedBody("a");
    private final List<JobRequest> requests = new ArrayList<>();
    private JobHubTest.TestJob made;

    private Job make(JobRequest request, JobContext context) {
        requests.add(request);
        assertSame(feed.world, context.world());
        assertSame(hub, context.hub());
        assertEquals(OVERWORLD, context.dimension());
        context.watch(BOX, (c, was, now) -> { });
        made = new JobHubTest.TestJob(request.id());
        return made;
    }

    private static JobRequest request(String id, String kind) {
        return new JobRequest(id, kind, Map.of("n", 3));
    }

    @Test
    void aKindIsStartedByName() {
        hub.register("test", this::make);
        hub.start(request("j1", "test"), feed, List.of(a));
        assertEquals(List.of(request("j1", "test")), requests);
        assertEquals(List.of("j1"), hub.running());
        assertEquals(Optional.of("j1"), hub.jobOf("a"));
        assertEquals(List.of("join a"), made.calls);
        assertEquals(Set.of("test"), hub.kinds());
    }

    @Test
    void aHeldSiteStaysUntilTheJobEnds() {
        hub.register("test", (request, context) -> {
            context.hold(BOX);
            return make(request, context);
        });
        hub.start(request("j1", "test"), feed, List.of(a));
        assertEquals(List.of(BOX), feed.held);
        hub.cancel("j1", "enough");
        hub.tick(1);
        assertEquals(List.of(), feed.held);
    }

    @Test
    void aJobSeesTheAnimalsTheDropsAndTheBlocksOfItsWorld() {
        feed.world.set(new Cell(3, 64, 3), "minecraft:oak_log[axis=y]");
        hub.register("test", (request, context) -> {
            assertEquals(List.of(COW), context.entities().near(new Cell(0, 64, 0), 8));
            assertEquals(List.of(BEEF), context.drops().near(new Cell(0, 64, 0), 8));
            assertEquals(List.of(new WorldScan.Found(new Cell(3, 64, 3), "minecraft:oak_log")),
                context.scan().find(new WorldScan.Query(Set.of("minecraft:oak_log"), new Cell(0, 64, 0), 8, 4, 4, 5)));
            return make(request, context);
        });
        hub.start(request("j1", "test"), feed, List.of(a));
        assertEquals(List.of("j1"), hub.running());
    }

    @Test
    void aJobsCellsAreOwnedOnlyInItsOwnDimension() {
        Cell mine = new Cell(1, 64, 1);
        hub.register("keeper", (request, context) -> new JobHubTest.TestJob(request.id()) {
            @Override public boolean owns(Cell cell) { return cell.equals(mine); }
        });
        hub.register("test", this::make);
        hub.start(request("nether", "keeper"), new Feed(NETHER), List.of(new ScriptedBody("n")));
        hub.start(request("j2", "test"), feed, List.of(a));
        assertTrue(hub.ownedByOther("j2", NETHER, mine));
        assertFalse(hub.ownedByOther("j2", OVERWORLD, mine), "the same cell of another dimension is free");
        assertFalse(hub.ownedByOther("nether", NETHER, mine), "its own");
    }

    @Test
    void aJobMadeElsewhereAnswersOnlyForTheDimensionItWasStartedIn() {
        Cell mine = new Cell(1, 64, 1);
        hub.register("test", this::make);
        hub.start(new JobHubTest.TestJob("made") {
            @Override public boolean owns(Cell cell) { return cell.equals(mine); }
        }, NETHER, List.of(new ScriptedBody("n")));
        hub.start(request("j2", "test"), feed, List.of(a));
        assertTrue(hub.ownedByOther("j2", NETHER, mine));
        assertFalse(hub.ownedByOther("j2", OVERWORLD, mine), "the same cell of another dimension is free");
        assertFalse(hub.ownedByOther("made", NETHER, mine), "its own");
    }

    @Test
    void aJobMustHaveADimensionAndARequestedOneAWorld() {
        assertThrows(NullPointerException.class, () -> hub.start(new JobHubTest.TestJob("made"), null, List.of(a)));
        hub.register("test", this::make);
        assertThrows(NullPointerException.class, () -> hub.start(request("j1", "test"), null, List.of(a)));
        assertThrows(NullPointerException.class, () -> hub.replace(request("j1", "test"), null, List.of(a), "x"));
        assertEquals(List.of(), hub.running(), "nothing changed");
        assertEquals(Optional.empty(), hub.jobOf("a"));
    }


    @Test
    void anUnknownKindIsRefusedAndNamed() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> hub.start(request("j1", "nope"), feed, List.of(a)));
        assertEquals("unknown_kind: nope", e.getMessage());
        assertEquals(Optional.empty(), hub.snapshot("j1"));
    }

    @Test
    void aKindIsRegisteredOnce() {
        hub.register("test", this::make);
        assertThrows(IllegalStateException.class, () -> hub.register("test", this::make));
    }

    @Test
    void aRequestTheFactoryRefusesLeavesNoJobAndNoWatch() {
        hub.register("test", (request, context) -> {
            context.watch(BOX, (c, was, now) -> { });
            throw JobPayload.bad("n");
        });
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> hub.start(request("j1", "test"), feed, List.of(a)));
        assertEquals("bad_request: n", e.getMessage());
        assertEquals(List.of(), feed.open);
        assertEquals(List.of(), hub.events(0));
        assertEquals(Optional.empty(), hub.jobOf("a"));
    }

    @Test
    void aBusyBodyOrAUsedIdIsRefusedBeforeTheFactoryRuns() {
        hub.register("test", this::make);
        hub.start(request("j1", "test"), feed, List.of(a));
        assertThrows(IllegalStateException.class, () -> hub.start(request("j1", "test"), feed, List.of()));
        assertThrows(IllegalStateException.class, () -> hub.start(request("j2", "test"), feed, List.of(a)));
        assertEquals(1, requests.size());
        assertEquals(1, feed.open.size());
    }

    @Test
    void theFactoryMustMakeTheJobItWasAskedFor() {
        hub.register("test", (request, context) -> new JobHubTest.TestJob("other"));
        assertThrows(IllegalStateException.class, () -> hub.start(request("j1", "test"), feed, List.of()));
        assertEquals(Optional.empty(), hub.snapshot("other"));
    }

    @Test
    void watchesCloseWhenTheJobEnds() {
        hub.register("test", this::make);
        hub.start(request("j1", "test"), feed, List.of(a));
        assertEquals(List.of(BOX), feed.open);
        hub.cancel("j1", "done");
        assertEquals(List.of(), feed.open);
    }

    @Test
    void watchesCloseWhenTheJobBreaks() {
        hub.register("test", (request, context) -> {
            context.watch(BOX, (c, was, now) -> { });
            return new JobHubTest.TestJob(request.id()) {
                @Override public void tick(long tick) { throw new IllegalStateException("boom"); }
            };
        });
        hub.start(request("j1", "test"), feed, List.of());
        hub.tick(1);
        assertEquals(List.of(), feed.open);
    }

    @Test
    void finishedJobsAreKeptUpToALimitOldestDroppedFirst() {
        JobHub small = new JobHub(2);
        for (String id : List.of("j1", "j2", "j3")) {
            small.start(new JobHubTest.TestJob(id), OVERWORLD, List.of());
            small.cancel(id, "x");
        }
        small.start(new JobHubTest.TestJob("live"), OVERWORLD, List.of());
        assertEquals(List.of("j2", "j3"), small.finished());
        assertEquals(Optional.empty(), small.snapshot("j1"));
        assertTrue(small.snapshot("j2").isPresent());
        assertTrue(small.snapshot("live").isPresent());
        assertThrows(IllegalArgumentException.class, () -> new JobHub(0));
    }

    @Test
    void oldEventsAreDroppedButKeepTheirNumbers() {
        for (int i = 0; i < JobHub.KEEP_EVENTS * 2 + 1; i++) hub.emit("j", "job_n", Map.of());
        assertEquals(JobHub.KEEP_EVENTS * 2L + 1, hub.cursor());
        List<JobEvent> kept = hub.events(0);
        assertTrue(kept.size() >= JobHub.KEEP_EVENTS && kept.size() <= JobHub.KEEP_EVENTS * 2, "kept " + kept.size());
        assertEquals(hub.cursor(), kept.getLast().seq());
        assertEquals(hub.cursor(), hub.events(hub.cursor() - 1).getFirst().seq());
        assertEquals(List.of(), hub.events(hub.cursor()));
    }

    @Test
    void theHubOwnsOneClaimTable() {
        hub.start(new JobHubTest.TestJob("j1"), OVERWORLD, List.of(a));
        ClaimKey stand = ClaimKey.stand(new Cell(0, 64, 0));
        hub.claims().claim(stand, "a", 0);
        hub.leave("j1", "a");
        assertEquals(Optional.empty(), hub.claims().owner(stand, 1), "a body that leaves holds nothing");
        hub.claims().claim(stand, "z", 0, 10);
        hub.tick(10);
        assertEquals(0, hub.claims().size(), "expired claims are purged");
    }

    @Test
    void aFinishedJobsBodiesHoldNoClaims() {
        hub.start(new JobHubTest.TestJob("j1"), OVERWORLD, List.of(a));
        hub.claims().claim(ClaimKey.zone("z"), "a", 0);
        hub.cancel("j1", "x");
        assertEquals(0, hub.claims().size());
    }
}
