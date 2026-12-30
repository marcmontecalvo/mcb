package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimResult;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldScan;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntBinaryOperator;

/**
 * A piece of wilderness with a gather job in it, on the simulator: the real navigator, motors and physics, drops that
 * lie in the world, furnaces, hunger and tools that wear. Grass on three of dirt on stone, all loaded; a body stands
 * on {@link #GROUND}.
 */
final class Wilds {
    static final int GROUND = 64;
    static final String JOB = "g";
    /** Longer than any walk, dig or pause of a body that has something to do. */
    private static final int STILL = 400;

    final GamePack pack = GamePack.vanilla();
    /** What the crew knows of its chests, once a job has begun. */
    com.vulpine.mcb.core.crew.CrewStock stock;
    final SimWorld world;
    final Simulation sim;
    /** What became of the world that the job did: job events in order. */
    final List<String> events = new ArrayList<>();
    private final Map<String, Watched> watched = new LinkedHashMap<>();
    private final List<String> still = new ArrayList<>();
    /** The bodies that broke a log of the tree rooted at a cell, and all blocks broken by body. */
    final Map<Cell, Set<String>> fellers = new TreeMap<>();
    final Map<String, List<Cell>> broken = new TreeMap<>();
    private final Map<Cell, Cell> trunks = new TreeMap<>();

    /** Since when a body neither moved nor worked nor had anything new. */
    private static final class Watched {
        Pose pose;
        Object held;
        long since;
    }

    Wilds() { this((x, z) -> 0); }

    /** Ground raised by {@code hill} over each column. */
    Wilds(IntBinaryOperator hill) {
        world = new SimWorld().drops(SimWorld.DropMode.ENTITIES).rest(c -> ground(c.y() - hill.applyAsInt(c.x(), c.z()), c.y()));
        sim = new Simulation(world);
        sim.hub().onError((job, where, error) -> { throw new AssertionError(where, error); });
        sim.hub().register(GatherJob.KIND, GatherJob.factory(pack, world -> sim.reachWorld(), (job, context) -> stock != null ? stock : (stock = new com.vulpine.mcb.core.crew.CrewStock(context.world()))));
        world.listen((cell, was, now) -> {
            if (TRACE) System.out.println("SET " + sim.tick() + " " + cell.text() + " " + was + " -> " + now);
            for (SimBody body : sim.bodies()) if (body.breaking().filter(cell::equals).isPresent()) note(body.id(), cell);
        });
    }

    private void note(String body, Cell cell) {
        broken.computeIfAbsent(body, id -> new ArrayList<>()).add(cell);
        Cell trunk = trunks.get(cell);
        if (trunk != null) fellers.computeIfAbsent(trunk, t -> new TreeSet<>()).add(body);
    }

    private static String ground(int y, int real) {
        if (real <= -60) return real < -64 ? "minecraft:void_air" : "minecraft:bedrock"; // as the server tells it
        if (y >= GROUND) return "minecraft:air";
        if (y == GROUND - 1) return "minecraft:grass_block[snowy=false]";
        return y >= GROUND - 4 ? "minecraft:dirt" : "minecraft:stone";
    }

    static Cell c(int x, int y, int z) { return new Cell(x, y, z); }

    Wilds put(int x, int y, int z, String state) {
        world.set(c(x, y, z), state);
        return this;
    }

    Wilds fill(int x, int y, int z, int toX, int toY, int toZ, String state) {
        world.fill(new Box(c(x, y, z), c(toX, toY, toZ)), state);
        return this;
    }

    Wilds tree(int x, int z, int height) {
        Cell foot = c(x, GROUND, z);
        world.plantTree(foot, "oak", height);
        for (int y = 0; y < height; y++) trunks.put(foot.offset(0, y, 0), foot);
        return this;
    }

    SimBody body(String id, int x, int z, Object... items) {
        var held = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < items.length; i += 2) held.put((String) items[i], (Integer) items[i + 1]);
        return sim.addBody(id, c(x, GROUND, z), held);
    }

    Wilds start(Map<String, Object> payload) {
        sim.hub().start(new JobRequest(JOB, GatherJob.KIND, payload), world, List.copyOf(sim.bodies()));
        return this;
    }

    Wilds gather(Object... wants) {
        var want = new LinkedHashMap<String, Object>();
        for (int i = 0; i < wants.length; i += 2) want.put((String) wants[i], wants[i + 1]);
        return start(Map.of("want", want, "starter_tools", false));
    }

    /** A block the game would show, not one of this job's own making. */
    String at(int x, int y, int z) { return world.state(c(x, y, z)); }

    boolean running() { return sim.hub().running().contains(JOB); }

    /** Prints what each body turns to, for a person who asks why (-Dmcb.trace=true). */
    private static final boolean TRACE = Boolean.getBoolean("mcb.trace");
    private final Map<String, String> told = new LinkedHashMap<>();

    private void tell(SimBody body) {
        String now = metrics(body.id()).get("state") + " " + body.currentOp() + " " + body.breaking().map(Cell::text).orElse("");
        if (now.equals(told.put(body.id(), now))) return;
        System.out.println("TRACE " + sim.tick() + " " + body.id() + " " + now + " at " + body.pose().cell().text()
            + " " + metrics(body.id()).get("step") + " " + body.items().contents() + " " + metrics(body.id()).get("failed"));
    }

    void step() {
        sim.step();
        if (TRACE) sim.bodies().forEach(this::tell);
        if (TRACE && sim.tick() % 20 == 0) sim.bodies().forEach(b -> System.out.println("POS " + sim.tick() + " " + b.id() + " " + b.pose().cell().text()));
        for (SimBody body : sim.bodies()) watch(body);
    }

    private void watch(SimBody body) {
        var seen = watched.computeIfAbsent(body.id(), id -> new Watched());
        Object held = body.inventory();
        boolean waits = sim.hub().jobOf(body.id()).isEmpty() || "done".equals(metrics(body.id()).get("state"))
            || String.valueOf(metrics(body.id()).get("state")).startsWith("furnace") || awaitsAHelperAtWork(body);
        if (waits || !body.pose().equals(seen.pose) || !held.equals(seen.held)) {
            seen.pose = body.pose();
            seen.held = held;
            seen.since = sim.tick();
        } else if (sim.tick() - seen.since == STILL) {
            still.add(body.id() + " at " + body.pose().cell().text() + " from tick " + seen.since + ": " + metrics(body.id()));
        }
    }

    /**
     * A named {@code help_coming} wait is no stall while another body is itself still moving or working (its last
     * change under {@link #STILL} ticks ago): the waiter has nothing to do but wait for that help. When every other
     * body stalls too, the waiter counts as stalled again.
     */
    private boolean awaitsAHelperAtWork(SimBody body) {
        if (!"help_coming".equals(metrics(body.id()).get("state"))) return false;
        for (SimBody other : sim.bodies()) {
            if (other == body || "help_coming".equals(metrics(other.id()).get("state"))) continue;
            var seen = watched.get(other.id());
            if (seen != null && sim.tick() - seen.since < STILL) return true;
        }
        return false;
    }

    /** Runs until the job ends; it must within {@code ticks}. */
    Wilds run(int ticks) {
        for (int i = 0; i < ticks && running(); i++) step();
        return this;
    }

    Wilds until(java.util.function.BooleanSupplier reached, int ticks) {
        for (int i = 0; !reached.getAsBoolean(); i++) {
            assertTrue(i < ticks && running(), () -> "never happened: " + report());
            step();
        }
        return this;
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> state() { return (Map<String, Object>) sim.hub().snapshot(JOB).orElseThrow().get("state"); }

    @SuppressWarnings("unchecked")
    Map<String, Object> metrics(String body) {
        return ((Map<String, Map<String, Object>>) state().get("bodies")).getOrDefault(body, Map.of());
    }

    int held(String item) { return sim.bodies().stream().mapToInt(b -> b.items().count(item)).sum(); }

    int left(String block) {
        return world.scan().find(new WorldScan.Query(Set.of(block), c(0, GROUND, 0), 64, 64, 64, 10_000)).size();
    }

    Wilds done() {
        assertEquals("done", state().get("stop"), this::report);
        assertEquals(List.of(), still, this::report);
        return this;
    }

    /** What the run took, for a person to read. */
    String report() {
        SimResult result = sim.result();
        var failed = new TreeMap<String, Object>();
        sim.bodies().forEach(b -> failed.put(b.id(), metrics(b.id())));
        return result + "\nstop=" + state().get("stop") + " missing=" + state().get("missing") + " have=" + state().get("have")
            + "\nstill=" + still + "\nplan=" + state().get("plan") + "\n" + failed
            + "\n" + sim.bodies().stream().map(b -> b.id() + " " + b.pose().cell().text() + " " + b.items().contents()).toList()
            + "\ndrops=" + world.itemEntities();
    }

    /** One line to compare runs by. */
    Wilds print(String name) {
        SimResult r = sim.result();
        System.out.println("SCENARIO " + name + " bodies=" + sim.bodies().size() + " ticks=" + sim.tick() + " stop=" + state().get("stop")
            + " within2=" + r.ticksWithin2() + " failures=" + r.failures() + " "
            + r.bodies().values().stream().map(b -> b.walking() + "w/" + b.acting() + "a/" + b.idle() + "i").toList() + " " + sim.bodies().stream().map(b -> metrics(b.id()).get("failed")).toList());
        return this;
    }
}
