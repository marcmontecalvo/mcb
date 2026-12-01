package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.crew.CrewStocks;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.BlockState;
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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A small world with chests and furnaces that work, for gather jobs whose bodies act by themselves. */
final class GatherRig implements WorldFeed {
    /** One furnace: 200 ticks an item; fuel is counted in items and never runs short. */
    static final class Furnace {
        String input;
        int inputs;
        String fuel;
        int fuels;
        String output;
        int outputs;
        long started;
    }

    static final String LOG = "minecraft:oak_log", COBBLE = "minecraft:cobblestone", STONE = "minecraft:stone",
        PICKAXE = "minecraft:wooden_pickaxe", FURNACE = "minecraft:furnace", RAW = "minecraft:raw_iron",
        IRON = "minecraft:iron_ingot", COAL = "minecraft:coal", CHEST = "minecraft:chest",
        TABLE = "minecraft:crafting_table", BEEF = "minecraft:beef";

    final GamePack pack = GamePack.vanilla();
    final MemoryWorld world = new MemoryWorld();
    final JobHub hub = new JobHub();
    final Set<Cell> blocks = new LinkedHashSet<>();
    final List<Entity> living = new ArrayList<>();
    final List<Drop> drops = new ArrayList<>();
    final Map<Cell, Map<String, Integer>> chests = new LinkedHashMap<>();
    final Map<Cell, Furnace> furnaces = new LinkedHashMap<>();
    final Map<String, ActingBody> bodies = new LinkedHashMap<>();
    final List<WorldScan.Query> scans = new ArrayList<>();
    private final Map<ClaimKey, Long> heldUntil = new LinkedHashMap<>();
    /** Each job's crew stock; set before the first start to share one between jobs. */
    CrewStocks stocks = CrewStocks.own();
    private boolean registered;
    /** The dimension this world is. */
    String dimension = "minecraft:overworld";
    long now;

    GatherRig() {
        for (int x = -16; x <= 16; x++) for (int z = -16; z <= 16; z++) world.set(new Cell(x, 63, z), "minecraft:bedrock");
        hub.onError((job, where, error) -> { throw new AssertionError(where, error); });
    }

    GatherRig put(int x, int y, int z, String state) {
        Cell cell = new Cell(x, y, z);
        world.set(cell, state);
        blocks.add(cell);
        return this;
    }

    GatherRig chest(int x, int y, int z, Map<String, Integer> holds) {
        put(x, y, z, CHEST);
        chests.put(new Cell(x, y, z), new LinkedHashMap<>(holds));
        return this;
    }

    GatherRig cow(String id, int x, int z) {
        living.add(new Entity(id, "minecraft:cow", x + 0.5, 64, z + 0.5, 1, 1, null, false, false));
        return this;
    }

    /** Someone outside the job keeps this claim alive for {@code ticks} from now. */
    GatherRig hold(ClaimKey key, long ticks) {
        heldUntil.put(key, now + ticks);
        hub.claims().claim(key, "other", now, 5);
        return this;
    }

    ActingBody body(String id, double x, double z) {
        var body = new ActingBody(id, this, x, z);
        bodies.put(id, body);
        return body;
    }

    GatherRig start(Map<String, Object> payload) {
        return start("g", payload, List.copyOf(bodies.values()));
    }

    /** Another job on the same hub (and, with {@link #stocks} shared, the same crew). */
    GatherRig start(String id, Map<String, Object> payload, List<ActingBody> members) {
        if (!registered) hub.register(GatherJob.KIND, GatherJob.factory(pack, ReachFixtures::world, stocks));
        registered = true;
        hub.start(new JobRequest(id, GatherJob.KIND, payload), this, List.copyOf(members));
        return this;
    }

    boolean running() { return running("g"); }

    boolean running(String id) { return hub.running().contains(id); }

    /** Runs until job {@code id} ends or {@code ticks} have passed. */
    GatherRig run(String id, int ticks) {
        for (int i = 0; i < ticks && running(id); i++) tick();
        return this;
    }

    Object stop(String id) {
        return ((Map<?, ?>) hub.snapshot(id).orElseThrow().get("state")).get("stop");
    }

    /** Runs until the job ends or {@code ticks} have passed. */
    GatherRig run(int ticks) {
        for (int i = 0; i < ticks && running(); i++) tick();
        return this;
    }

    void until(java.util.function.BooleanSupplier reached) {
        for (int i = 0; !reached.getAsBoolean(); i++) {
            if (i > 3000 || !running()) throw new AssertionError("never happened: " + state());
            tick();
        }
    }

    void tick() {
        now++;
        heldUntil.forEach((key, until) -> {
            if (now <= until) hub.claims().claim(key, "other", now, 5);
        });
        bodies.values().forEach(ActingBody::tick);
        hub.tick(now);
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> state() { return (Map<String, Object>) hub.snapshot("g").orElseThrow().get("state"); }

    Object stop() { return state().get("stop"); }
    Object missing() { return state().get("missing"); }

    @SuppressWarnings("unchecked")
    Map<String, Object> metrics(String body) { return ((Map<String, Map<String, Object>>) state().get("bodies")).get(body); }

    @SuppressWarnings("unchecked")
    Map<String, Integer> failed(String body) { return (Map<String, Integer>) metrics(body).get("failed"); }

    @SuppressWarnings("unchecked")
    Map<String, Integer> have() { return (Map<String, Integer>) state().get("have"); }

    int placed(String block) {
        int n = 0;
        for (int x = -16; x <= 16; x++) for (int z = -16; z <= 16; z++) for (int y = 62; y <= 68; y++) {
            String state = world.state(new Cell(x, y, z));
            if (state != null && BlockState.name(state).equals(block)) n++;
        }
        return n;
    }

    @Override public String dimension() { return dimension; }
    @Override public WorldView world() { return world; }

    @Override
    public EntityView entities() {
        return (x, y, z, radius) -> living.stream().filter(e -> Math.hypot(e.x() - x, e.z() - z) <= radius)
            .sorted(Comparator.comparing(Entity::uuid)).toList();
    }

    @Override
    public DropView drops() {
        return (x, y, z, radius) -> drops.stream()
            .filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= radius)
            .sorted(Comparator.comparing(Drop::uuid)).toList();
    }

    @Override public Watch watch(Box box, WorldChanges changes) { return () -> {}; }

    @Override
    public WorldScan scan() {
        return query -> {
            scans.add(query);
            return blocks.stream().filter(query.area()::contains)
                .filter(c -> world.state(c) != null && query.blocks().contains(BlockState.name(world.state(c))))
                .sorted(Comparator.comparingLong((Cell c) -> c.distanceSquared(query.centre())).thenComparing(c -> c))
                .limit(query.limit()).map(c -> new WorldScan.Found(c, BlockState.name(world.state(c)))).toList();
        };
    }
}
