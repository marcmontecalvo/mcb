package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.Players;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Companion jobs on a real hub, with scripted bodies and a list of who is online. */
final class Rig implements WorldFeed, Players {
    static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";

    final JobHub hub = new JobHub();
    final PlaceBook places = new PlaceBook();
    final PortalBook portals = new PortalBook();
    final MemoryWorld world = new MemoryWorld(), nether = new MemoryWorld();
    final Map<String, Player> online = new LinkedHashMap<>();
    final Map<String, ScriptedBody> bodies = new LinkedHashMap<>();
    /** Null: the body has no player. */
    final Map<String, String> dimensions = new LinkedHashMap<>();
    /** A body's player name when it is not its id (the fleet's "default" body plays as MCBot). */
    final Map<String, String> names = new LinkedHashMap<>();
    /** What the bodies see: the entities within the asked radius of the asked point. */
    final List<Entity> seen = new ArrayList<>();
    /** What lies on the ground near any point asked for. */
    final List<com.vulpine.mcb.core.world.Drop> lying = new ArrayList<>();
    /** The id of the job `start`, `status` and `state` speak of; set another to start a second job. */
    String job = "j";
    long now;

    /** Both worlds, read as they are now. */
    final Gates gates = new Gates(portals, id -> new Gates.Side(id.equals(NETHER) ? nether : world, WorldScan.over(id.equals(NETHER) ? nether : world)))
        .with(new Gates.Yard(id -> id.equals(NETHER) ? new Under() : this, (request, context) -> {
            this.building.run();
            return new FakeBuild(request, context, this.buildFails);
        }, this::standing));
    /** How the next build ends when it does not stand; null when it does. */
    String buildFails;
    /** The height at which the game puts a portal in the nether. */
    int floor = 64;
    /** And how far aside of where one would look for it. */
    int aside = 2, south = 1;
    /** Hears of each build job that is made. */
    Runnable building = () -> { };

    private List<Cell> standing(String dimension, Cell centre, int reach) {
        return (dimension.equals(NETHER) ? nether : world).cells().stream().filter(c -> Math.abs(c.x() - centre.x()) <= reach && Math.abs(c.z() - centre.z()) <= reach)
            .filter(c -> (dimension.equals(NETHER) ? nether : world).state(c).startsWith("minecraft:nether_portal")).toList();
    }

    /** The nether as a job works in it. */
    private final class Under implements WorldFeed {
        @Override public String dimension() { return NETHER; }
        @Override public WorldView world() { return nether; }
        @Override public EntityView entities() { return Rig.this.entities(); }
        @Override public DropView drops() { return Rig.this.drops(); }
        @Override public WorldScan scan() { return WorldScan.over(nether); }
        @Override public Watch watch(Box box, WorldChanges changes) { return () -> { }; }
    }

    Rig() {
        for (int x = -40; x <= 40; x++) for (int z = -5; z <= 5; z++) nether.set(new Cell(x, 63, z), "minecraft:netherrack");
        for (int x = -20; x <= 120; x++) for (int z = -5; z <= 5; z++) world.set(new Cell(x, 63, z), "minecraft:stone");
        hub.register(GotoJob.KIND, GotoJob.factory(this, places, gates));
        hub.register(FollowJob.KIND, FollowJob.factory(this, gates));
        hub.register(FollowJob.GUARD, FollowJob.guards(this, places, gates));
        hub.register(PortalJob.KIND, PortalJob.factory(this, places, gates));
        hub.onError((job, where, error) -> { throw new AssertionError(where, error); });
    }

    ScriptedBody body(String id, double x) {
        var body = new ScriptedBody(id);
        at(body, x);
        bodies.put(id, body);
        dimensions.put(id, OVERWORLD);
        return body;
    }

    /** A lit portal across the way at x, two wide at z 0 and 1, its sill in the ground. */
    static void portal(MemoryWorld in, int x) {
        for (int z = -1; z <= 2; z++) for (int y = 63; y <= 67; y++) {
            boolean frame = z < 0 || z > 1 || y == 63 || y == 67;
            in.set(new Cell(x, y, z), frame ? "minecraft:obsidian" : "minecraft:nether_portal[axis=z]");
        }
    }

    /** The game takes the body through: from now on it is at x in that dimension. */
    void taken(ScriptedBody body, String dimension, double x) {
        dimensions.put(body.id(), dimension);
        at(body, x);
    }

    /** Steve stands on the ground at x. */
    Rig steve(double x) {
        return steve(x, 64, true, OVERWORLD);
    }

    Rig steve(double x, double y, boolean onGround, String dimension) {
        online.put("steve", new Player("Steve", dimension, x, y, 0.5, onGround));
        return this;
    }

    void logout() {
        online.remove("steve");
    }

    void at(ScriptedBody body, double x) {
        body.pose(new Pose(x, 64, 0.5, 0, 0, true));
    }

    /** Starts the job with every body added so far. */
    Rig start(String kind, Map<String, Object> payload) {
        hub.start(new JobRequest(job, kind, payload), this, bodies.values());
        return this;
    }

    Rig tick() {
        hub.tick(++now);
        return this;
    }

    Rig ticks(int n) {
        for (int i = 0; i < n; i++) tick();
        return this;
    }

    /** The body's first walk asks the hub who owns a cell, each time anew. */
    void assertWalkLeavesOthersCellsAlone(ScriptedBody body) {
        var others = ((WalkRules) body.calls().getFirst().args().get(1)).others();
        Cell cell = new Cell(10, 64, 0);
        assertFalse(others.test(cell), "nobody's");
        hub.start(new OwningJob(Box.of(cell, cell)), dimension(), List.of());
        assertTrue(others.test(cell), "the build's");
        assertFalse(others.test(cell.offset(1, 0, 0)), "beside it");
        hub.cancel(OwningJob.ID, "done");
        assertFalse(others.test(cell), "the build is over");
    }

    String status() {
        return (String) hub.snapshot(job).orElseThrow().get("status");
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> state() {
        return (Map<String, Object>) hub.snapshot(job).orElseThrow().get("state");
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> state(String body) {
        return (Map<String, Object>) ((Map<String, Object>) state().get("bodies")).get(body);
    }

    @Override public Optional<Player> find(String name) {
        return Optional.ofNullable(online.get(name.toLowerCase(Locale.ROOT)));
    }

    @Override public Optional<Player> body(String id) {
        String dimension = dimensions.get(id);
        if (dimension == null) return Optional.empty();
        Pose p = bodies.get(id).pose();
        return Optional.of(new Player(names.getOrDefault(id, id), dimension, p.x(), p.y(), p.z(), p.onGround()));
    }

    /** The dimension the jobs run in. */
    String dimension = "minecraft:overworld";

    @Override public String dimension() { return dimension; }
    @Override public WorldView world() { return world; }
    @Override public EntityView entities() {
        return (x, y, z, radius) -> seen.stream()
            .filter(e -> Math.sqrt(Math.pow(e.x() - x, 2) + Math.pow(e.y() - y, 2) + Math.pow(e.z() - z, 2)) <= radius)
            .toList();
    }
    @Override public DropView drops() { return (x, y, z, radius) -> List.copyOf(lying); }
    @Override public WorldScan scan() { return WorldScan.over(world); }
    @Override public Watch watch(Box box, WorldChanges changes) { return () -> { }; }
}
