package com.vulpine.mcb.core.supply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimHuman;
import com.vulpine.mcb.core.sim.SimResult;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Supply units end to end in the simulator: real walks, real container ops, real placement. */
class SupplySimTest {
    private static final String PLANKS = "minecraft:oak_planks";
    /** Not cobblestone: that is scaffold stock, which a body never deposits (Items.SCAFFOLD_ITEMS). */
    private static final String COBBLE = "minecraft:andesite";
    private static final String LANTERN = "minecraft:lantern";
    private static final String NUGGET = "minecraft:iron_nugget";
    private static final String TORCH = "minecraft:torch";
    private static final String TABLE = "minecraft:crafting_table";
    private static final String CHEST = "minecraft:chest";
    private static final Box FLOOR = Box.of(new Cell(-5, 64, -5), new Cell(45, 64, 15));
    private static final long MAX_TICKS = 6000;

    private SimWorld world;
    private Simulation sim;
    private ClaimTable claims;
    private SupplyLedger ledger;
    private final List<Map<String, Integer>> heard = new ArrayList<>();

    @BeforeEach
    void setUp() {
        world = new SimWorld();
        world.fill(FLOOR, "minecraft:stone");
        sim = new Simulation(world);
        claims = new ClaimTable();
        ledger = new SupplyLedger("job", claims, world, ItemFacts.vanilla(), RecipeBook.vanilla(), this::freeSpot);
        ledger.onShortfall(heard::add);
    }

    /**
     * Stands in for reach's FreeSpot until it lands: the nearest air cell (Manhattan within 2 of
     * the center, same y) with a solid block under it and air above, not the body's feet, not taken.
     */
    private Optional<Cell> freeSpot(Cell center, Cell feet, Set<Cell> taken) {
        Cell best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int d = Math.abs(dx) + Math.abs(dz);
                if (d > 2) continue;
                Cell c = center.offset(dx, 0, dz);
                if (c.equals(feet) || taken.contains(c)) continue;
                if (!isAir(world.state(c)) || !isAir(world.state(c.offset(0, 1, 0)))) continue;
                String below = world.state(c.offset(0, -1, 0));
                if (below == null || isAir(below)) continue;
                if (d < bestDistance || (d == bestDistance && c.compareTo(best) < 0)) {
                    best = c;
                    bestDistance = d;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private static boolean isAir(String state) {
        return state != null && BlockState.isAir(state);
    }

    // ---- helpers ----

    private static Map<String, Integer> map(Object... kv) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return m;
    }

    /** A chest in the world that the ledger has already seen, with its real contents. */
    private Cell knownChest(Cell cell, Map<String, Integer> contents) {
        world.putContainer(cell, CHEST, contents);
        ledger.observe(cell, contents, 0, "earlier");
        return cell;
    }

    private int inChest(Cell cell, String item) {
        return world.container(cell).orElseThrow().count(item);
    }

    private int carried(String body, String item) {
        return sim.body(body).items().count(item);
    }

    private int blocks(String name) {
        int n = 0;
        for (Cell c : FLOOR.grow(10)) {
            String s = world.state(c);
            if (s != null && BlockState.name(s).equals(name)) n++;
        }
        return n;
    }

    private SimBody body(String id, Cell feet) {
        return sim.addBody(id, feet);
    }

    private FetchJob fetchJob(Map<String, Map<String, Integer>> wants) {
        return new FetchJob("fetch", ledger, b -> ledger.fetch(b, wants.get(b.id())));
    }

    private SimResult run(FetchJob job, Consumer<Simulation> perTick) {
        sim.start(job);
        for (long i = 0; i < MAX_TICKS && !sim.hub().running().isEmpty(); i++) {
            sim.step();
            perTick.accept(sim);
        }
        assertTrue(sim.hub().running().isEmpty(), "job still running after " + MAX_TICKS + " ticks");
        return sim.result();
    }

    private SimResult run(FetchJob job) {
        return run(job, s -> {});
    }

    private Fetch fetch(FetchJob job, String body) {
        return (Fetch) job.task(body);
    }

    private void summary(String name, SimResult r) {
        StringBuilder sb = new StringBuilder("SUPPLYSIM ").append(name).append(" ticks=").append(r.ticks());
        r.bodies().forEach((id, s) -> sb.append(' ').append(id).append("[walk=").append(s.walking())
            .append(" act=").append(s.acting()).append(" idle=").append(s.idle()).append(']'));
        System.out.println(sb);
    }

    private void assertNoClaimsLeft(String... bodies) {
        for (String b : bodies) {
            assertEquals(List.of(), claims.keysOf(b, sim.tick()), "claims left by " + b);
        }
    }

    private Function<Body, Task> stowAll() {
        return ledger::stow;
    }

    // ---- scenarios ----

    @Test
    void twoBodiesShareChests() {
        Cell c1 = knownChest(new Cell(10, 65, 0), map(PLANKS, 100));
        Cell c2 = knownChest(new Cell(13, 65, 0), map(PLANKS, 100));
        body("a", new Cell(0, 65, 0));
        body("b", new Cell(0, 65, 2));
        ledger.setNeed(map(PLANKS, 192));

        FetchJob job = fetchJob(Map.of("a", map(PLANKS, 96), "b", map(PLANKS, 96)));
        SimResult r = run(job);
        summary("twoBodiesShareChests", r);

        assertEquals(JobStatus.DONE, sim.hub().snapshot("fetch").map(s -> JobStatus.valueOf((String) s.get("status")))
            .orElseThrow());
        assertEquals(Task.Status.DONE, job.task("a").tick(sim.tick()));
        assertEquals(Task.Status.DONE, job.task("b").tick(sim.tick()));
        assertEquals(96, carried("a", PLANKS));
        assertEquals(96, carried("b", PLANKS));
        assertEquals(200 - 192, inChest(c1, PLANKS) + inChest(c2, PLANKS));
        assertEquals(Map.of(), r.failures());
        assertNoClaimsLeft("a", "b");
    }

    @Test
    void threeBodiesAgainstTheNeed() {
        Cell c1 = knownChest(new Cell(10, 65, 0), map(PLANKS, 100));
        Cell c2 = knownChest(new Cell(13, 65, 0), map(PLANKS, 100));
        Cell c3 = knownChest(new Cell(16, 65, 0), map(PLANKS, 87));
        body("a", new Cell(0, 65, 0));
        body("b", new Cell(0, 65, 2));
        body("c", new Cell(0, 65, 4));
        ledger.setNeed(map(PLANKS, 287));

        FetchJob job = fetchJob(Map.of("a", map(PLANKS, 128), "b", map(PLANKS, 128), "c", map(PLANKS, 128)));
        int[] peak = {0};
        SimResult r = run(job, s -> {
            int total = carried("a", PLANKS) + carried("b", PLANKS) + carried("c", PLANKS);
            peak[0] = Math.max(peak[0], total);
            assertTrue(total <= 287, "carried " + total + " at tick " + s.tick() + ": " + ledger.snapshot(s.tick()));
        });
        summary("threeBodiesAgainstTheNeed", r);

        for (String id : List.of("a", "b", "c")) {
            assertEquals(Task.Status.DONE, job.task(id).tick(sim.tick()), id + " " + job.task(id).reason());
        }
        assertEquals(287, carried("a", PLANKS) + carried("b", PLANKS) + carried("c", PLANKS));
        assertEquals(0, inChest(c1, PLANKS) + inChest(c2, PLANKS) + inChest(c3, PLANKS));
        assertEquals(287, peak[0]);
        assertNoClaimsLeft("a", "b", "c");
    }

    @Test
    void humanEmptiesChestWhileBodyWalks() {
        Cell near = knownChest(new Cell(10, 65, 0), map(PLANKS, 100));
        Cell far = knownChest(new Cell(30, 65, 0), map(PLANKS, 100));
        body("a", new Cell(0, 65, 0));
        sim.addHuman(SimHuman.scripted("h", new Cell(5, 65, 9)).at(10).take(near, map(PLANKS, 100)));

        FetchJob job = fetchJob(Map.of("a", map(PLANKS, 64)));
        SimResult r = run(job);
        summary("humanEmptiesChestWhileBodyWalks", r);

        assertEquals(Task.Status.DONE, job.task("a").tick(sim.tick()));
        assertEquals(64, carried("a", PLANKS));
        assertEquals(36, inChest(far, PLANKS));
        assertEquals(0, inChest(near, PLANKS));
        assertTrue(ledger.container(near).orElseThrow().contents().isEmpty(), "ledger still believes: "
            + ledger.container(near));
        assertTrue(fetch(job, "a").result().shortBy().isEmpty());
        assertNoClaimsLeft("a");
    }

    @Test
    void humanEmptiesTheOnlyChest() {
        Cell only = knownChest(new Cell(10, 65, 0), map(PLANKS, 100));
        body("a", new Cell(0, 65, 0));
        SimBody b = body("b", new Cell(0, 65, 2));
        sim.addHuman(SimHuman.scripted("h", new Cell(5, 65, 9)).at(10).take(only, map(PLANKS, 100)));

        FetchJob first = new FetchJob("first", ledger, x -> ledger.fetch(x, map(PLANKS, 64)));
        sim.start(first, List.of(sim.body("a")));
        for (int i = 0; i < MAX_TICKS && !sim.hub().running().isEmpty(); i++) sim.step();
        long firstEnd = sim.tick();

        assertEquals(Task.Status.DONE, first.task("a").tick(firstEnd));
        assertEquals(map(PLANKS, 64), fetch(first, "a").result().shortBy());
        assertEquals(map(PLANKS, 64), ledger.shortfall());
        assertEquals(List.of(map(PLANKS, 64)), heard);
        assertEquals(0, carried("a", PLANKS));

        FetchJob second = new FetchJob("second", ledger, x -> ledger.fetch(x, map(PLANKS, 64)));
        sim.start(second, List.of(b));
        for (int i = 0; i < MAX_TICKS && !sim.hub().running().isEmpty(); i++) sim.step();
        summary("humanEmptiesTheOnlyChest", sim.result());

        assertEquals(Task.Status.DONE, second.task("b").tick(sim.tick()));
        assertEquals(map(PLANKS, 64), fetch(second, "b").result().shortBy());
        assertEquals(1, heard.size(), "shortfall reported again: " + heard);
        assertNoClaimsLeft("a", "b");
    }

    @Test
    void fullInventory() {
        String diorite = "minecraft:diorite";
        Cell planks = knownChest(new Cell(10, 65, 0), map(PLANKS, 100));
        Cell spare = knownChest(new Cell(13, 65, 0), Map.of());
        sim.addBody("a", new Cell(0, 65, 0), map(COBBLE, 18 * 64, diorite, 18 * 64));
        ledger.setNeed(map(PLANKS, 64));

        FetchJob job = fetchJob(Map.of("a", map(PLANKS, 64)));
        SimResult r = run(job);
        summary("fullInventory", r);

        assertEquals(Task.Status.DONE, job.task("a").tick(sim.tick()), job.task("a").reason());
        assertEquals(64, carried("a", PLANKS), "ledger: " + ledger.snapshot(sim.tick()));
        int deposited = inChest(planks, COBBLE) + inChest(spare, COBBLE) + inChest(planks, diorite)
            + inChest(spare, diorite);
        assertTrue(deposited > 0, "nothing was deposited");
        assertEquals(36 * 64, carried("a", COBBLE) + carried("a", diorite) + deposited);
        assertTrue(fetch(job, "a").result().shortBy().isEmpty());
        assertEquals(Map.of(), r.failures());
        assertNoClaimsLeft("a");
    }

    /** 36 slots of ONE junk item: no chest holds all of it, so it goes in parts to the chests with room. */
    @Test
    void fullInventoryOfOneJunkItem() {
        Cell planks = knownChest(new Cell(10, 65, 0), map(PLANKS, 100));
        Cell spare = knownChest(new Cell(13, 65, 0), Map.of());
        sim.addBody("a", new Cell(0, 65, 0), map(COBBLE, 36 * 64));
        ledger.setNeed(map(PLANKS, 64));

        FetchJob job = fetchJob(Map.of("a", map(PLANKS, 64)));
        SimResult r = run(job);
        summary("fullInventoryOfOneJunkItem", r);

        assertEquals(64, carried("a", PLANKS), "ticks=" + r.ticks() + " failures=" + r.failures() + " shortBy="
            + fetch(job, "a").result().shortBy() + " ledger=" + ledger.snapshot(sim.tick()));
        assertTrue(inChest(planks, COBBLE) + inChest(spare, COBBLE) > 0);
    }

    @Test
    void missingItemWithRecipe() {
        knownChest(new Cell(10, 65, 0), map(NUGGET, 32, TORCH, 4));
        knownChest(new Cell(13, 65, 0), map(PLANKS, 16));
        body("a", new Cell(0, 65, 0));
        body("b", new Cell(0, 65, 2));
        assertEquals(0, blocks(TABLE));

        FetchJob job = fetchJob(Map.of("a", map(LANTERN, 2), "b", map(LANTERN, 2)));
        SimResult r = run(job);
        summary("missingItemWithRecipe", r);

        assertEquals(Task.Status.DONE, job.task("a").tick(sim.tick()), job.task("a").reason());
        assertEquals(Task.Status.DONE, job.task("b").tick(sim.tick()), job.task("b").reason());
        assertEquals(1, blocks(TABLE), "ledger: " + ledger.snapshot(sim.tick()));
        assertEquals(2, carried("a", LANTERN));
        assertEquals(2, carried("b", LANTERN));
        assertTrue(ledger.shortfall().isEmpty(), ledger.shortfall().toString());
        assertNoClaimsLeft("a", "b");
    }

    @Test
    void missingItemWithoutRecipe() {
        knownChest(new Cell(10, 65, 0), map(PLANKS, 50));
        body("a", new Cell(0, 65, 0));
        String diamond = "minecraft:diamond";

        FetchJob job = fetchJob(Map.of("a", map(diamond, 3)));
        SimResult r = run(job);
        summary("missingItemWithoutRecipe", r);

        assertEquals(Task.Status.DONE, job.task("a").tick(sim.tick()));
        assertEquals(map(diamond, 3), fetch(job, "a").result().shortBy());
        assertEquals(List.of(map(diamond, 3)), heard);
        assertEquals(0, carried("a", diamond));

        // asking again does not report it again
        FetchJob again = new FetchJob("again", ledger, x -> ledger.fetch(x, map(diamond, 3)));
        sim.start(again, List.of(sim.body("a")));
        for (int i = 0; i < MAX_TICKS && !sim.hub().running().isEmpty(); i++) sim.step();
        assertEquals(1, heard.size(), heard.toString());
        assertNoClaimsLeft("a");
    }

    @Test
    void stowAtTheEnd() {
        Cell chest = knownChest(new Cell(10, 65, 0), Map.of());
        sim.addBody("a", new Cell(0, 65, 0), map(PLANKS, 40, "minecraft:iron_pickaxe", 1, "minecraft:bread", 8));
        ledger.setNeed(Map.of());

        FetchJob job = new FetchJob("stow", ledger, stowAll());
        SimResult r = run(job);
        summary("stowAtTheEnd", r);

        assertEquals(Task.Status.DONE, job.task("a").tick(sim.tick()));
        assertEquals(0, carried("a", PLANKS));
        assertEquals(40, inChest(chest, PLANKS));
        assertEquals(1, carried("a", "minecraft:iron_pickaxe"));
        assertEquals(8, carried("a", "minecraft:bread"));
        assertEquals(map(PLANKS, 40), ((Stow) job.task("a")).stowed());
        assertFalse(r.failures().containsKey("container_full"));
        assertNoClaimsLeft("a");
    }
}
