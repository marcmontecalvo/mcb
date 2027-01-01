package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A circuit goes in as the game places it, is set by hand, and gets its power last. */
class RedstoneSimTest {
    private static final String STONE = "minecraft:stone_bricks";
    private static final Cell CHEST = new Cell(-4, 65, -4);
    private static final Cell LEVER = new Cell(0, 66, 0), REPEATER = new Cell(1, 66, 0), COMPARATOR = new Cell(3, 66, 0), LAMP = new Cell(5, 66, 0);

    @Test
    void whatIsSetByHandIsSetAndTheLeverComesLast() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 6; x++) cells.put(new Cell(x, 65, 0), STONE);
        cells.put(LEVER, "minecraft:lever[face=floor,facing=north,powered=true]");
        cells.put(REPEATER, "minecraft:repeater[delay=4,facing=west,locked=false,powered=true]");
        cells.put(new Cell(2, 66, 0), "minecraft:redstone_wire[east=side,north=none,power=15,south=none,west=side]");
        cells.put(COMPARATOR, "minecraft:comparator[facing=west,mode=subtract,powered=true]");
        cells.put(new Cell(4, 66, 0), "minecraft:redstone_wire[east=side,north=none,power=15,south=none,west=side]");
        cells.put(LAMP, "minecraft:redstone_lamp[lit=true]");
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 16, "minecraft:lever", 1, "minecraft:repeater", 1, "minecraft:redstone", 2,
            "minecraft:comparator", 1, "minecraft:redstone_lamp", 1, "minecraft:scaffolding", 16));
        List<Cell> changed = new ArrayList<>();
        w.listen((c, was, now) -> { if (cells.containsKey(c)) changed.add(c); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("4", property(w, REPEATER, "delay"));
        assertEquals("subtract", property(w, COMPARATOR, "mode"));
        assertEquals("true", property(w, LEVER, "powered"));
        assertEquals(LEVER, changed.getLast());
    }

    /** A row of hoppers under a floor, with walls on both sides: nobody gets to them once the floor is in. */
    @Test
    void whatTheWallsCloseInGoesInBeforeThem() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 65; y <= 67; y++) for (int x = 0; x <= 4; x++) for (int z = 0; z <= 4; z++) cells.put(new Cell(x, y, z), STONE);
        cells.put(new Cell(0, 65, 2), "minecraft:chest[facing=west,type=single,waterlogged=false]");
        for (int x = 1; x <= 3; x++) cells.put(new Cell(x, 65, 2), "minecraft:hopper[enabled=true,facing=west]");
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 80, "minecraft:chest", 1, "minecraft:hopper", 3, "minecraft:scaffolding", 32));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (int x = 1; x <= 3; x++) assertEquals("west", property(w, new Cell(x, 65, 2), "facing"));
    }

    /** The first drawing of the sugar cane farm: hoppers under mud, behind a channel of water, and the first of them against the chest. */
    @Test
    void theHopperUnderTheMudWaitsForNoChest() {
        String[][] layers = {{"#####", "#####", "Shhh#", "#####", "#####"}, {"#####", "#www#", "gmmm#", "#####", "#####"},
            {".....", "ggggg", "ggggg", "#####", "....."}};
        Map<Character, String> key = Map.of('#', STONE, 'g', "minecraft:glass", 'm', "minecraft:mud", 'w', "minecraft:water[level=0]", '.', "minecraft:air",
            'S', "minecraft:chest[facing=west,type=single,waterlogged=false]", 'h', "minecraft:hopper[enabled=true,facing=west]");
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 0; y < 3; y++) for (int z = 0; z < 5; z++) for (int x = 0; x < 5; x++) cells.put(new Cell(x, 65 + y, z), key.get(layers[y][z].charAt(x)));
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 64, "minecraft:chest", 1, "minecraft:hopper", 3, "minecraft:mud", 3, "minecraft:glass", 16,
            "minecraft:water_bucket", 3, "minecraft:scaffolding", 32));
        List<Cell> put = new ArrayList<>();
        w.listen((c, was, now) -> { if (cells.containsKey(c)) put.add(c); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (int x = 1; x <= 3; x++) {
            Cell hopper = new Cell(x, 65, 2), mud = new Cell(x, 66, 2);
            assertTrue(put.indexOf(hopper) < put.indexOf(mud), "the mud went in over the empty cell " + hopper.text());
            assertEquals(put.indexOf(mud), put.lastIndexOf(mud), "the mud was dug out again");
        }
    }

    @Test
    void powerComesAfterTheMachineAndTntAfterTheLever() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 6; x++) cells.put(new Cell(x, 65, 0), STONE);
        Cell torch = new Cell(0, 66, 0), piston = new Cell(2, 66, 0), pushed = new Cell(2, 67, 0), lever = new Cell(4, 66, 0), tnt = new Cell(6, 66, 0);
        cells.put(torch, "minecraft:redstone_torch[lit=true]");
        cells.put(new Cell(1, 66, 0), "minecraft:redstone_wire[east=side,north=none,power=15,south=none,west=side]");
        cells.put(piston, "minecraft:piston[extended=false,facing=up]");
        cells.put(pushed, STONE);
        cells.put(lever, "minecraft:lever[face=floor,facing=north,powered=true]");
        cells.put(tnt, "minecraft:tnt[unstable=false]");
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 16, "minecraft:lever", 1, "minecraft:piston", 1, "minecraft:redstone", 1,
            "minecraft:redstone_torch", 1, "minecraft:tnt", 1, "minecraft:scaffolding", 16));
        List<Cell> order = new ArrayList<>();
        w.listen((c, was, now) -> { if (cells.containsKey(c)) order.add(c); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(order.indexOf(torch) > order.indexOf(piston) && order.indexOf(torch) > order.indexOf(pushed), order.toString());
        assertEquals(tnt, order.getLast(), order.toString());
        assertEquals("true", property(w, lever, "powered"));
    }

    /** A pool of one cell; an observer that looks into it is one of its walls, and the dust behind that hears the water come. */
    @Test
    void whatHearsAnObserverComesAfterItsWater() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 3; z++) cells.put(new Cell(x, 65, z), STONE);
        Cell water = new Cell(1, 66, 1), observer = new Cell(1, 66, 2), dust = new Cell(1, 66, 3);
        for (Cell wall : List.of(new Cell(0, 66, 1), new Cell(2, 66, 1), new Cell(1, 66, 0))) cells.put(wall, STONE);
        cells.put(water, "minecraft:water[level=0]");
        cells.put(observer, "minecraft:observer[facing=north,powered=false]");
        cells.put(dust, "minecraft:redstone_wire[east=none,north=side,power=0,south=side,west=none]");
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 32, "minecraft:observer", 1, "minecraft:redstone", 1, "minecraft:water_bucket", 1, "minecraft:scaffolding", 16));
        List<Cell> order = new ArrayList<>();
        w.listen((c, was, now) -> { if (cells.containsKey(c)) order.add(c); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(order.indexOf(observer) < order.indexOf(water), order.toString());
        assertEquals(dust, order.getLast(), order.toString());
    }

    /** Dust on sand on the block that powers it, and a pole that takes scaffolding: that comes down before the lever and the TNT. */
    @Test
    void whatWaitsForEachOtherHasItsTurn() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 24; x++) cells.put(new Cell(x, 65, 0), STONE);
        for (int y = 66; y <= 73; y++) cells.put(new Cell(2, y, 0), STONE);
        Cell lever = new Cell(12, 66, 0), tnt = new Cell(24, 66, 0);
        cells.put(new Cell(0, 66, 0), "minecraft:redstone_block");
        cells.put(new Cell(0, 67, 0), "minecraft:sand");
        cells.put(new Cell(0, 68, 0), "minecraft:redstone_wire[east=side,north=side,power=0,south=side,west=side]");
        cells.put(lever, "minecraft:lever[face=floor,facing=north,powered=true]");
        cells.put(tnt, "minecraft:tnt[unstable=false]");
        for (Cell c : Box.of(new Cell(0, 66, -1), new Cell(24, 73, 1))) cells.putIfAbsent(c, "minecraft:air");
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(34, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 48, "minecraft:lever", 1, "minecraft:redstone_block", 1, "minecraft:redstone", 1,
            "minecraft:sand", 1, "minecraft:tnt", 1, "minecraft:scaffolding", 32));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(8000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:tnt[unstable=false]", w.state(tnt));
        assertEquals("true", property(w, lever, "powered"));
    }

    @Test
    void tntIsNotPutWhereItWouldGoOff() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 1; x++) cells.put(new Cell(x, 65, 0), STONE);
        Cell tnt = new Cell(1, 66, 0);
        cells.put(new Cell(0, 66, 0), "minecraft:redstone_block");
        cells.put(tnt, "minecraft:tnt[unstable=false]");
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 16, "minecraft:redstone_block", 1, "minecraft:tnt", 1, "minecraft:scaffolding", 16));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(4000);
        assertEquals("minecraft:air", w.state(tnt));
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("tnt_would_go_off", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
    }

    /**
     * Six bots took turns with one piston of the base: put down beside a comparator that was still on, it shot out at once, its head stood where
     * the drawing has air, and out it came again, 29 times (live, January 1). It waits until the power is off, or nothing else is left.
     */
    @Test
    void aPistonThatIsDrawnInWaitsWhileItIsUnderPower() {
        Cell piston = new Cell(1, 66, 0), lever = new Cell(0, 66, 0), other = new Cell(5, 65, 5);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 1; x++) cells.put(new Cell(x, 65, 0), STONE);
        String off = "minecraft:lever[face=floor,facing=north,powered=false]";
        cells.put(lever, off);
        cells.put(piston, "minecraft:piston[extended=false,facing=north]");
        cells.put(other, STONE);
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        cells.forEach((c, state) -> { if (!c.equals(piston) && !c.equals(other)) w.set(c, state); });
        w.set(lever, off.replace("false", "true"));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-6, 65, -2), Map.of("minecraft:piston", 1, STONE, 1));
        b.start();
        b.run(j -> !"site".equals(j.snapshot().get("phase")), 200);
        Crew crew = b.job.crew();
        long tick = b.sim.tick();
        crew.orderLatches(0, tick);
        assertTrue(crew.held(piston));
        w.set(lever, off);
        crew.orderLatches(0, tick);
        assertTrue(!crew.held(piston), "the power is off");
        w.set(lever, off.replace("false", "true"));
        crew.orderLatches(0, tick);
        crew.orderLatches(200, tick);
        assertTrue(!crew.held(piston), "nobody has anything else to do");
    }

    /** A repeater that is locked with nothing or something in it, and the one that locks it; both get power as soon as they stand. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"true, false", "false, false", "true, true", "false, true"})
    void aLockedRepeaterRemembersWhatIsDrawn(boolean on, boolean wrongBefore) {
        Cell latch = new Cell(2, 66, 2), lock = new Cell(2, 66, 3);
        String repeater = "minecraft:repeater[delay=1,facing=%s,locked=%s,powered=%s]";
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 4; x++) for (int z = 0; z <= 4; z++) cells.put(new Cell(x, 65, z), STONE);
        cells.put(latch, repeater.formatted("east", true, on));
        cells.put(lock, repeater.formatted("south", false, true));
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 32, "minecraft:repeater", 6, "minecraft:scaffolding", 16));
        if (wrongBefore) {
            for (int x = 0; x <= 4; x++) for (int z = 0; z <= 4; z++) w.set(new Cell(x, 65, z), STONE);
            w.set(latch, repeater.formatted("east", true, !on));
            w.set(lock, repeater.formatted("south", false, true));
        }
        w.listen((c, was, now) -> {
            if (!c.equals(latch) && !c.equals(lock)) return;
            boolean standsLock = w.state(lock).startsWith("minecraft:repeater"), standsLatch = w.state(latch).startsWith("minecraft:repeater");
            if (standsLock && !"true".equals(property(w, lock, "powered"))) w.set(lock, repeater.formatted("south", false, true));
            if (!standsLatch) return;
            String next = repeater.formatted("east", standsLock, !standsLock || "true".equals(property(w, latch, "powered")));
            if (!next.equals(w.state(latch))) w.set(latch, next);
        });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("true", property(w, latch, "locked"));
        assertEquals(String.valueOf(on), property(w, latch, "powered"));
    }

    private static String property(SimWorld w, Cell c, String name) {
        return com.vulpine.mcb.core.world.BlockState.property(w.state(c), name);
    }

    private static final Cell PISTON = new Cell(1, 66, 0), HEAD = new Cell(1, 67, 0), GOLD = new Cell(1, 68, 0), BULB = new Cell(5, 66, 0), DARK = new Cell(9, 66, 0);
    private static final String STICKY = "minecraft:sticky_piston[extended=%s,facing=up]", ARM = "minecraft:piston_head[facing=up,short=false,type=sticky]";
    private static final String COPPER = "minecraft:waxed_copper_bulb[lit=%s,powered=%s]";

    /** A sticky piston drawn out and a bulb drawn lit, both without power, and a dark bulb, as the game has them. */
    private SimBuild machine(SimWorld w, int bodies, Map<String, Integer> power) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 10; x++) for (int z = -1; z <= 1; z++) cells.put(new Cell(x, 65, z), STONE);
        cells.put(PISTON, STICKY.formatted(true));
        cells.put(HEAD, ARM);
        cells.put(GOLD, "minecraft:gold_block");
        cells.put(BULB, COPPER.formatted(true, false));
        cells.put(DARK, COPPER.formatted(false, false));
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        Map<String, Integer> chest = new LinkedHashMap<>(Map.of(STONE, 40, "minecraft:sticky_piston", 1, "minecraft:gold_block", 1, "minecraft:waxed_copper_bulb", 2,
            "minecraft:scaffolding", 32));
        chest.putAll(power);
        w.putContainer(CHEST, "minecraft:chest", chest);
        int[] out = {0};
        w.listen((c, was, now) -> {
            boolean on = powers(now), off = powers(was);
            if (on == off) return;
            if (c.distanceSquared(PISTON) == 1) {
                // three ticks to come all the way out, and only then does it hold the block over it
                boolean holds = ARM.equals(w.state(HEAD));
                out[0] = on ? 3 : 0;
                w.set(PISTON, STICKY.formatted(on));
                w.set(HEAD, on ? "minecraft:moving_piston[facing=up,type=sticky]" : holds ? "minecraft:gold_block" : "minecraft:air");
                if (off && holds) w.set(GOLD, "minecraft:air");
            }
            for (Cell bulb : List.of(BULB, DARK)) {
                if (c.offset(0, -1, 0).equals(bulb) && String.valueOf(on ? now : was).contains("torch")) continue; // it does not power what it stands on
                if (c.distanceSquared(bulb) == 1) w.set(bulb, COPPER.formatted(on != "true".equals(property(w, bulb, "lit")), on));
            }
        });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6, 65, -2 + 2 * i), Map.of("minecraft:iron_pickaxe", 1));
        b.start();
        b.run(job -> {
            if (out[0] > 0 && --out[0] == 0) w.set(HEAD, ARM);
            return false;
        }, 6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        return b;
    }

    private static boolean powers(String state) {
        return state != null && (state.startsWith("minecraft:redstone_block") || state.startsWith("minecraft:redstone_torch"));
    }

    private static void assertStarted(SimWorld w, SimBuild b) {
        assertEquals(List.of(STICKY.formatted(false), "minecraft:gold_block", "minecraft:air"), List.of(w.state(PISTON), w.state(HEAD), w.state(GOLD)), () -> String.valueOf(b.job.snapshot()));
        assertEquals("true", property(w, BULB, "lit"));
        assertTrue(!"true".equals(property(w, DARK, "lit")));
        for (Cell c : Box.of(new Cell(-3, 64, -4), new Cell(14, 70, 4))) assertTrue(!powers(w.state(c)), c.text());
        assertEquals(List.of(), b.job.snapshot().get("not_pulsed"));
    }

    @Test
    void aFinishedMachineGetsItsPulses() {
        SimWorld w = new SimWorld();
        assertStarted(w, machine(w, 1, Map.of("minecraft:redstone_block", 1)));
    }

    @Test
    void aCrewGivesThemWithATorch() {
        SimWorld w = new SimWorld();
        assertStarted(w, machine(w, 3, Map.of("minecraft:redstone_torch", 1)));
    }

    @Test
    void withNothingToGiveThemWithTheBuildEndsAndSaysSo() {
        SimWorld w = new SimWorld();
        SimBuild b = machine(w, 1, Map.of());
        assertTrue(!"true".equals(property(w, BULB, "lit")));
        assertEquals(List.of(Map.of("cell", BULB.text(), "reason", "no_power"), Map.of("cell", PISTON.text(), "reason", "no_power")), b.job.snapshot().get("not_pulsed"));
    }
}
