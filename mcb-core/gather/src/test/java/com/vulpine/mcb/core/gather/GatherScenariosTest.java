package com.vulpine.mcb.core.gather;

import static com.vulpine.mcb.core.gather.Wilds.GROUND;
import static com.vulpine.mcb.core.gather.Wilds.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimHuman;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The gather job end to end on the simulator (scenarios G1 to G10). */
class GatherScenariosTest {
    private static final String LOG = "minecraft:oak_log", COBBLE = "minecraft:cobblestone", STONE = "minecraft:stone",
        IRON_ORE = "minecraft:iron_ore", RAW_IRON = "minecraft:raw_iron", PICKAXE = "minecraft:stone_pickaxe",
        WOOD_PICKAXE = "minecraft:wooden_pickaxe", TABLE = "minecraft:crafting_table", CHEST = "minecraft:chest[facing=north]",
        WATER = "minecraft:water", BREAD = "minecraft:bread", BEEF = "minecraft:beef";

    /** A hill of stone to the east with its side bare, trees to the west. */
    private static Wilds forestAndHillside() {
        var wilds = new Wilds((x, z) -> x < 12 ? 0 : Math.min(8, x - 11));
        wilds.fill(12, 60, -12, 14, 64, 12, STONE);
        return wilds.tree(-6, -5, 5).tree(-9, 2, 5).tree(-4, 6, 6).tree(-14, -2, 5);
    }

    private static void bodies(Wilds wilds, int count, Object... items) {
        for (int i = 0; i < count; i++) wilds.body("b" + i, 4 * i, 0, items);
    }

    @Test
    void g1StonePickaxeFromNothing() {
        var wilds = forestAndHillside();
        wilds.body("a", 0, 0);
        wilds.gather(PICKAXE, 1).run(6000).print("G1").done();
        assertEquals(1, wilds.held(PICKAXE));
    }

    @Test
    void g2IronPickaxeWithCoalAndSmelting() {
        var wilds = forestAndHillside();
        for (int z = -2; z <= 2; z++) wilds.put(15, 64, z, "minecraft:coal_ore");
        for (int z = -8; z <= -5; z++) wilds.put(15, 64, z, IRON_ORE).put(16, 64, z, IRON_ORE);
        wilds.body("a", 0, 0);
        wilds.gather("minecraft:iron_pickaxe", 1).run(12000).print("G2").done();
        assertEquals(1, wilds.held("minecraft:iron_pickaxe"));
    }

    private static Wilds grove(int bodies) {
        var wilds = new Wilds();
        for (int row = 0; row < 7; row++) for (int i = 0; i < 10; i++) wilds.tree(-27 + 6 * i, 8 + 6 * row, 5);
        bodies(wilds, bodies);
        wilds.gather(LOG, 300).run(60_000).print("G3 logs").done();
        // Each body ends the tree it has begun: at most one tree of 5 over the count per body.
        assertTrue(wilds.held(LOG) >= 300 && wilds.held(LOG) <= 300 + bodies * 5, wilds::report);
        wilds.fellers.forEach((tree, by) -> assertEquals(1, by.size(), () -> tree.text() + " felled by " + by));
        return wilds;
    }

    private static void speedup(Wilds one, Wilds three, double atLeast) {
        speedup(one, three, atLeast, 10);
    }

    /** Bodies are within 2 blocks on less than {@code 1/closeShare} of the ticks. */
    private static void speedup(Wilds one, Wilds three, double atLeast, int closeShare) {
        double speedup = (double) one.sim.tick() / three.sim.tick();
        assertTrue(speedup >= atLeast, () -> "speedup " + speedup + "\n" + three.report());
        assertTrue(three.sim.result().ticksWithin2() < three.sim.tick() / closeShare, three::report);
    }

    @Test
    void g3ThreeBodiesFellThreeTimesTheTrees() {
        var one = grove(1);
        grove(2);
        speedup(one, grove(3), 2.2);
    }

    private static Wilds quarry(int bodies) {
        var wilds = new Wilds();
        wilds.fill(-24, 60, 6, 24, 64, 30, STONE);
        bodies(wilds, bodies, PICKAXE, 4);
        wilds.gather(COBBLE, 360).run(60_000).print("G3 stone").done();
        assertTrue(wilds.held(COBBLE) >= 360, wilds::report);
        return wilds;
    }

    @Test
    void g3ThreeBodiesMineStoneApart() {
        var one = quarry(1);
        quarry(2);
        // The last deposit is shared, as in the ore below, so how long they are close hangs on where the count runs out:
        // for 330 to 390 blocks 0 to 280 ticks of some 2100, and 263 of 2415 for 390 whatever gap a walk jumps.
        speedup(one, quarry(3), 2.2, 6);
    }

    private static Wilds veins(int bodies) {
        var wilds = new Wilds();
        for (int i = 0; i < 9; i++) {
            int x = -24 + 6 * i, z = 8 + i * 5 % 16;
            wilds.fill(x, 56, z, x + 1, 58, z + 1, IRON_ORE);
        }
        bodies(wilds, bodies, PICKAXE, 4, LOG, 16);
        wilds.gather(RAW_IRON, 96).run(60_000).print("G3 ore").done();
        assertTrue(wilds.held(RAW_IRON) >= 96, wilds::report);
        // A vein begun is mined out: of each, all 12 blocks stand or none do.
        for (int i = 0; i < 9; i++) {
            int x = -24 + 6 * i, z = 8 + i * 5 % 16;
            long standing = java.util.stream.IntStream.rangeClosed(56, 58).boxed()
                .flatMap(y -> java.util.stream.IntStream.of(x, x + 1).boxed().flatMap(dx -> java.util.stream.IntStream.of(z, z + 1)
                    .mapToObj(dz -> Wilds.c(dx, y, dz)))).filter(c -> IRON_ORE.equals(wilds.world.state(c))).count();
            assertTrue(standing == 0 || standing == 12, "vein " + i + " left at " + standing + "\n" + wilds.report());
        }
        return wilds;
    }

    @Test
    void g3ThreeBodiesMineOreApart() {
        var one = veins(1);
        veins(2);
        // Eight veins of twelve, seven blocks under the grass, for three.
        // Bodies share a finishing vein and the tunnel to it (pooled deposits, docs/GATHERING.md), so
        // they are close for more than a tenth of the ticks. Every close tick is that finishing tunnel: two bodies dig
        // it side by side to the end (310 of 2739 ticks before Dec 17; 393 of 2735 once a change near a route stopped
        // replanning a walk whose steps still hold). A sixth still means they spread over separate veins until then.
        speedup(one, veins(3), 2, 6);
    }

    @Test
    void g4SomeoneElseTakesTheOreOnTheWay() {
        var wilds = new Wilds();
        wilds.put(16, 64, 0, IRON_ORE).put(-20, 64, 4, IRON_ORE);
        wilds.body("a", 0, 0, PICKAXE, 1);
        wilds.sim.addHuman(SimHuman.scripted("p", c(16, 64, 3)).at(30).breakBlock(c(16, 64, 0)));
        wilds.start(Map.of("want", Map.of(RAW_IRON, 1), "spare_pickaxes", 0, "carry_logs", 0, "starter_tools", false));
        int idle = 0, run = 0;
        while (wilds.running() && wilds.sim.tick() < 1000) {
            wilds.step();
            SimBody body = wilds.sim.body("a");
            run = wilds.running() && !body.busy() ? run + 1 : 0;
            // What it waits for later is its own drop.
            if (wilds.at(-20, 64, 4).equals(IRON_ORE)) idle = Math.max(idle, run);
        }
        wilds.print("G4 ore").done();
        assertEquals(List.of(c(-20, 64, 4)), wilds.broken.get("a"));
        assertTrue(idle <= 2, "idle ticks in a row after the ore went: " + idle);
    }

    @Test
    void g4SomeoneElseCutsTheTreeOnTheWay() {
        var wilds = new Wilds().tree(16, 0, 5).tree(-22, 0, 5);
        wilds.body("a", 0, 0);
        var human = SimHuman.scripted("p", c(16, 64, 4)).at(5);
        for (int y = 0; y < 5; y++) human.breakBlock(c(16, GROUND + y, 0));
        wilds.sim.addHuman(human);
        wilds.gather(LOG, 5).run(3000).print("G4 tree").done();
        assertEquals(Map.of(c(-22, 64, 0), Set.of("a")), wilds.fellers);
    }

    @Test
    void g5SomeoneEmptiesTheChestTheHelpersFill() {
        var wilds = new Wilds();
        wilds.put(2, 64, -4, CHEST);
        wilds.fill(-10, 60, 8, 10, 64, 14, STONE);
        bodies(wilds, 3, PICKAXE, 3, TABLE, 1);
        var human = SimHuman.scripted("p", c(4, 64, -4));
        for (int tick = 100; tick < 6000; tick += 50) human.at(tick).take(c(2, 64, -4), Map.of(COBBLE, 64));
        wilds.sim.addHuman(human);
        wilds.start(Map.of("want", Map.of("minecraft:furnace", 6), "starter_tools", false, "explore_cap", 0,
            "deliver", Map.of("container", List.of(2, 64, -4))));
        while (wilds.running() && wilds.sim.tick() < 12_000) {
            wilds.step();
        }
        wilds.print("G5").done();
        for (String id : List.of("b0", "b1", "b2")) assertEquals(2, wilds.metrics(id).get("crafted"), "split 2/2/2: " + wilds.report());
        assertEquals(6, wilds.world.container(c(2, 64, -4)).orElseThrow().count("minecraft:furnace"), wilds::report);
    }

    @Test
    void g5HelpForOneFurnace() {
        var wilds = new Wilds();
        wilds.put(2, 64, -4, CHEST);
        wilds.fill(-10, 60, 8, 10, 64, 14, STONE);
        bodies(wilds, 3, PICKAXE, 3, TABLE, 1);
        var human = SimHuman.scripted("p", c(4, 64, -4));
        for (int tick = 100; tick < 6000; tick += 50) human.at(tick).take(c(2, 64, -4), Map.of(COBBLE, 64));
        wilds.sim.addHuman(human);
        wilds.start(Map.of("want", Map.of("minecraft:furnace", 1), "starter_tools", false, "explore_cap", 0,
            "deliver", Map.of("container", List.of(2, 64, -4))));
        boolean waited = false;
        while (wilds.running() && wilds.sim.tick() < 12_000) {
            wilds.step();
            for (String id : List.of("b0", "b1", "b2")) waited |= "help_coming".equals(wilds.metrics(id).get("state"));
        }
        wilds.print("G5 help").done();
        assertTrue(waited, "a helper names what it waits for: " + wilds.report());
    }

    @Test
    void g6ARefillStaysOnItsSite() {
        var wilds = new Wilds();
        wilds.put(3, 64, 0, CHEST);
        wilds.fill(8, 60, -6, 14, 64, 6, STONE);
        for (int i = 0; i < 4; i++) wilds.tree(60, 8 * i, 5);
        bodies(wilds, 2, PICKAXE, 2);
        wilds.start(Map.of("want", Map.of(COBBLE, 64), "explore_cap", 0, "home", List.of(0, 64, 0), "starter_tools", false,
            "deliver", Map.of("container", List.of(3, 64, 0))));
        while (wilds.running() && wilds.sim.tick() < 8000) {
            wilds.step();
            for (SimBody body : wilds.sim.bodies()) {
                assertTrue(Math.hypot(body.pose().x(), body.pose().z()) < 30, wilds::report);
            }
        }
        wilds.print("G6").done();
        assertTrue(wilds.world.container(c(3, 64, 0)).orElseThrow().count(COBBLE) >= 64, wilds::report);
    }

    @Test
    void g6ARefillWithNothingOnItsSiteEndsThere() {
        var wilds = new Wilds();
        wilds.put(3, 64, 0, CHEST);
        for (int i = 0; i < 4; i++) wilds.tree(50, 8 * i, 5);
        wilds.body("a", 0, 0);
        wilds.start(Map.of("want", Map.of(LOG, 8), "explore_cap", 0, "home", List.of(0, 64, 0), "starter_tools", false,
            "deliver", Map.of("container", List.of(3, 64, 0)))).run(600).print("G6 none");
        assertEquals("missing", wilds.state().get("stop"), wilds::report);
        assertEquals(0, wilds.sim.result().bodies().get("a").walking());
    }

    @Test
    void g7OreBesideWaterAndLavaIsLeft() {
        var wilds = new Wilds();
        wilds.put(8, 60, 0, IRON_ORE).put(8, 60, 1, WATER);
        wilds.put(10, 60, 6, IRON_ORE).put(11, 60, 6, "minecraft:lava");
        wilds.put(-14, 60, 0, IRON_ORE);
        wilds.body("a", 0, 0, PICKAXE, 1);
        wilds.gather(RAW_IRON, 1).run(3000).print("G7 wet").done();
        assertEquals(IRON_ORE, wilds.at(8, 60, 0));
        assertEquals(IRON_ORE, wilds.at(10, 60, 6));
    }

    @Test
    void g7GravelFallsIntoTheWayDown() {
        var wilds = new Wilds();
        wilds.fill(-6, 58, -6, 6, 63, 6, "minecraft:gravel");
        wilds.fill(-6, 63, -6, 6, 63, 6, "minecraft:sand");
        wilds.put(4, 50, 2, IRON_ORE).put(4, 50, 3, IRON_ORE);
        wilds.body("a", 0, 0, PICKAXE, 2, "minecraft:stone_shovel", 1);
        wilds.gather(RAW_IRON, 2).run(6000).print("G7 gravel").done();
    }

    @Test
    void g8AToolThatWearsOutIsMadeAgainWhereTheBodyStands() {
        var wilds = new Wilds();
        wilds.fill(6, 56, -8, 16, 63, 8, STONE);
        SimBody body = wilds.body("a", 0, 0, WOOD_PICKAXE, 1, TABLE, 1, LOG, 8);
        for (int i = 0; i < 40; i++) body.items().wear(WOOD_PICKAXE);
        wilds.gather(COBBLE, 100).run(8000).print("G8").done();
        assertTrue(wilds.held(COBBLE) >= 100, wilds::report);
        // The body holds cobble when the pickaxe breaks, so the replacement is a stone pickaxe made at once, not a wooden
        // one first. Its table is not lost: kept, or placed as the job's station where the body stood.
        assertEquals(1, wilds.held(PICKAXE), wilds::report);
        assertEquals(1, wilds.held(TABLE) + wilds.left(TABLE), "its table is kept or stands as the job's station: " + wilds.report());
    }

    /**
     * 300 cobble from flat ground over stone to bedrock, no stone showing. The owner saw a body dig a vertical shaft to
     * y=-59 and stop 22 short (no_progress); at this head it reaches 300 from a pit near the surface, never near bedrock.
     * These pin that, for each way a body starts: tool, table, logs, trees about, or kept to its home.
     */
    private static Wilds threeHundredCobble(Wilds wilds, String name) {
        wilds.gather(COBBLE, 300).run(60_000).print(name);
        assertTrue(wilds.held(COBBLE) >= 300, wilds::report);
        assertTrue(wilds.broken.get("a").stream().allMatch(cell -> cell.y() > 0), "it stays near the surface: " + wilds.report());
        return wilds.done();
    }

    private static Wilds flatWithTrees() {
        return new Wilds().tree(-6, -5, 5).tree(-9, 2, 5).tree(-4, 6, 6).tree(-14, -2, 5);
    }

    @Test
    void p9ThreeHundredCobbleFromFlatGroundIsReached() {
        var wilds = new Wilds();
        wilds.body("a", 0, 0, WOOD_PICKAXE, 1, TABLE, 1, LOG, 8);
        threeHundredCobble(wilds, "P9 flat");
    }

    @Test
    void p9ABodyWithNothingMakesItsToolsFromTheTreesAndReachesThreeHundred() {
        var wilds = flatWithTrees();
        wilds.body("a", 0, 0);
        threeHundredCobble(wilds, "P9 bare");
    }

    @Test
    void p9AStonePickaxeNearlyWornOutIsMadeAgainWithoutATable() {
        var wilds = flatWithTrees();
        SimBody body = wilds.body("a", 0, 0, PICKAXE, 1);
        for (int i = 0; i < 120; i++) body.items().wear(PICKAXE);
        threeHundredCobble(wilds, "P9 worn");
    }

    @Test
    void p9ABodyHoldingCobbleWithAWornWoodenPickaxeReachesThreeHundred() {
        var wilds = new Wilds();
        SimBody body = wilds.body("a", 0, 0, WOOD_PICKAXE, 1, TABLE, 1, LOG, 8, COBBLE, 30);
        for (int i = 0; i < 50; i++) body.items().wear(WOOD_PICKAXE);
        threeHundredCobble(wilds, "P9 held");
    }

    @Test
    void p9ABodyKeptToItsHomeReachesThreeHundred() {
        var wilds = new Wilds();
        wilds.body("a", 0, 0, WOOD_PICKAXE, 1, TABLE, 1, LOG, 8);
        wilds.start(Map.of("want", Map.of(COBBLE, 300), "explore_cap", 0, "home", List.of(0, 64, 0), "starter_tools", false));
        wilds.run(60_000).print("P9 local");
        assertTrue(wilds.held(COBBLE) >= 300, wilds::report);
        wilds.done();
    }

    /** Dirt to y=1 for 45 cells round: the stone the body can see is below its feet or at the edge of the dirt. */
    @Test
    void p9StoneUnderSixtyBlocksOfDirtIsReached() {
        var wilds = new Wilds();
        wilds.fill(-45, 1, -45, 45, 59, 45, "minecraft:dirt");
        wilds.body("a", 0, 0, WOOD_PICKAXE, 1, TABLE, 1, LOG, 8);
        wilds.gather(COBBLE, 300).run(60_000).print("P9 deep");
        assertTrue(wilds.held(COBBLE) >= 300, wilds::report);
        wilds.done();
    }

    @Test
    void g8APickaxeThatBreaksUndergroundIsMadeAgainThere() {
        var wilds = new Wilds();
        wilds.fill(4, 30, 4, 6, 32, 6, IRON_ORE);
        SimBody body = wilds.body("a", 0, 0, PICKAXE, 1, TABLE, 1, LOG, 8);
        for (int i = 0; i < 70; i++) body.items().wear(PICKAXE);
        wilds.gather(RAW_IRON, 20).run(12_000).print("G8 underground").done();
        assertTrue(wilds.held(RAW_IRON) >= 20, wilds::report);
    }

    @Test
    void aFullBodyInTheOpenThrowsAwayWhatItDigsThrough() {
        var wilds = new Wilds();
        wilds.fill(4, 40, 2, 12, 63, 10, "minecraft:granite").fill(7, 44, 5, 8, 45, 6, IRON_ORE);
        var held = new ArrayList<Object>(List.of(PICKAXE, 1));
        for (String wool : List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan",
            "purple", "blue", "brown", "green", "red", "black")) {
            held.addAll(List.of("minecraft:" + wool + "_wool", 1, "minecraft:" + wool + "_carpet", 1));
        }
        held.addAll(List.of("minecraft:clay", 1, TABLE, 1));
        SimBody body = wilds.body("a", 0, 0, held.toArray());
        wilds.start(Map.of("want", Map.of(RAW_IRON, 8), "spare_pickaxes", 0, "carry_logs", 0, "starter_tools", false));
        wilds.run(12_000).print("full").done();
        assertTrue(wilds.held(RAW_IRON) >= 8, wilds::report);
        assertEquals(1, body.items().count("minecraft:clay"), "its own");
    }

    private static Wilds pasture(int bodies, String animal, int count, Object... items) {
        var wilds = new Wilds();
        for (int i = 0; i < count; i++) {
            wilds.sim.addAnimal(animal + i, "minecraft:" + animal, c(-27 + 6 * (i % 10), GROUND, 8 + 5 * (i / 10)), i);
        }
        bodies(wilds, bodies, items);
        return wilds;
    }

    @Test
    void g9ThreeBodiesShareTheAnimals() {
        for (String[] kind : new String[][] {{"cow", "minecraft:stone_sword", BEEF}, {"sheep", "minecraft:shears", "minecraft:white_wool"}}) {
            var ticks = new long[4];
            for (int bodies = 1; bodies <= 3; bodies++) {
                var wilds = pasture(bodies, kind[0], 70, kind[1], 1);
                wilds.gather(kind[2], 96).run(30_000).print("G9 " + kind[0]).done();
                assertTrue(wilds.held(kind[2]) >= 96, wilds::report);
                ticks[bodies] = wilds.sim.tick();
            }
            assertTrue(ticks[1] >= 2 * ticks[3], () -> kind[0] + " " + java.util.Arrays.toString(ticks));
        }
    }

    @Test
    void g9AHungryBodyEatsAtFourteenAndHuntsAtTen() {
        var wilds = pasture(1, "cow", 6, "minecraft:stone_sword", 1, BREAD, 2);
        wilds.fill(6, 60, -8, 12, 64, 0, STONE);
        SimBody body = wilds.sim.body("b0").vitals(new Vitals(20, 20, 14, 0));
        wilds.gather("minecraft:dirt", 8).until(() -> body.vitals().food() > 14, 400).run(2000).print("G9 eat").done();
        assertEquals(1, body.items().count(BREAD));

        for (String animal : List.of("cow", "pig", "chicken", "sheep")) {
            wilds = pasture(1, animal, 6, "minecraft:stone_sword", 1);
            SimBody starved = wilds.sim.body("b0").vitals(new Vitals(20, 20, 10, 0));
            wilds.gather("minecraft:dirt", 8).run(6000).print("G9 hungry " + animal).done();
            assertTrue(starved.vitals().food() > 10, wilds::report);
        }
    }

    @Test
    void aHungryBodyWithNothingToHuntEatsFromTheCrewChest() {
        var wilds = new Wilds().tree(8, 8, 5).tree(-8, 8, 5);
        wilds.world.putContainer(c(2, 64, -4), CHEST, Map.of(BREAD, 4));
        SimBody body = wilds.body("b0", 0, 0).vitals(new Vitals(20, 20, 10, 0));
        wilds.start(Map.of("want", Map.of("minecraft:dirt", 8), "starter_tools", false, "home", List.of(0, 64, 0),
            "deliver", Map.of("container", List.of(2, 64, -4))));
        // The crew has looked in the chest before: what it holds is known.
        wilds.stock.addContainer(c(2, 64, -4));
        wilds.stock.observe(c(2, 64, -4), Map.of(BREAD, 4), 0, "earlier");
        wilds.until(() -> body.vitals().food() > 10, 400).run(3000).print("G9 chest").done();
        assertTrue(body.vitals().food() > 10, wilds::report);
    }

    @Test
    void aHungryBodyWithNothingToHuntAsksATeammateWhoCarriesFood() {
        var wilds = new Wilds().tree(8, 8, 5).tree(-8, 8, 5);
        SimBody body = wilds.body("b0", 0, 0).vitals(new Vitals(20, 20, 10, 0));
        wilds.body("b1", 3, 0, BREAD, 6);
        wilds.gather("minecraft:dirt", 60).until(() -> body.vitals().food() > 10, 1200).run(3000).print("G9 mate").done();
        assertTrue(body.vitals().food() > 10, wilds::report);
    }

    /** 36 kinds of a few each: a full bag of what a gather job has no use for. */
    private static void fillWithJunk(SimBody body) {
        String[] kinds = {"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan",
            "purple", "blue", "brown", "green", "red", "black"};
        for (int i = 0; i < 36; i++) {
            body.items().add("minecraft:" + kinds[i % 16] + (i < 16 ? "_wool" : i < 32 ? "_concrete" : "_terracotta"), 1 + i % 3);
        }
    }

    /**
     * A hungry body whose bag filled with what came in with the work and is of no use to it, and who is handed bread,
     * throws the cheapest of it away to take the bread, as a player does (run 20261218T232742729399Z, for a build: the
     * stack lay at its feet until {@code no_pickup}).
     */
    @Test
    void aHungryBodyWithAFullBagThrowsAwayWhatCameInUnwantedToTakeTheBread() {
        var wilds = new Wilds().tree(8, 8, 5).tree(-8, 8, 5);
        SimBody body = wilds.body("b0", 0, 0);
        wilds.body("b1", 3, 0, BREAD, 6);
        wilds.gather("minecraft:dirt", 60);
        wilds.step();
        fillWithJunk(body);
        assertEquals(0, body.inventory().freeSlots(), "the bag is full");
        body.vitals(new Vitals(20, 20, 10, 0));
        wilds.until(() -> body.vitals().food() > 10, 1200);
        assertTrue(body.vitals().food() > 10, wilds::report);
        assertEquals(2, body.items().count("minecraft:bread"), "half of six was taken, and one of it eaten");
    }

    /** What a body brought along to the job is the operator's, not the job's to throw away: no room is said so. */
    @Test
    void aHungryBodyWhoseBagIsFullOfWhatItBroughtAlongIsNotMadeToThrowItAway() {
        var wilds = new Wilds().tree(8, 8, 5).tree(-8, 8, 5);
        SimBody body = wilds.body("b0", 0, 0);
        fillWithJunk(body);
        wilds.body("b1", 3, 0, BREAD, 6);
        body.vitals(new Vitals(20, 20, 10, 0));
        var kept = body.items().contents();
        wilds.gather("minecraft:dirt", 60);
        wilds.until(() -> ((Map<?, ?>) wilds.metrics("b0").get("failed")).containsKey("no_room"), 1200);
        assertEquals(kept, body.items().contents(), "nothing of it was thrown away");
    }

    /** Issue #63: a starving body goes to look for game when none is in view, as a player does, then hunts and eats. */
    @Test
    void aHungryBodyWithNoAnimalInViewGoesLookingForGameAndEats() {
        var wilds = new Wilds().tree(8, 8, 5).tree(-8, 8, 5);
        for (int i = 0; i < 3; i++) wilds.sim.addAnimal("cow" + i, "minecraft:cow", c(46 + 3 * i, GROUND, 4), i);
        SimBody body = wilds.body("b0", 0, 0, "minecraft:stone_sword", 1).vitals(new Vitals(20, 20, 10, 0));
        wilds.gather("minecraft:dirt", 8).until(() -> body.vitals().food() > 10, 6000).run(8000).print("G9 seek game").done();
        assertTrue(body.vitals().food() > 10, wilds::report);
    }

    /** A search for game that finds none ends: the hunger is given up on and the work goes on. */
    @Test
    void aHungryBodyThatFindsNoGameEverywhereGivesUpLookingAndKeepsWorking() {
        var wilds = new Wilds().tree(8, 8, 5).tree(-8, 8, 5);
        wilds.body("b0", 0, 0, "minecraft:stone_sword", 1).vitals(new Vitals(20, 20, 10, 0));
        wilds.start(Map.of("want", Map.of("minecraft:dirt", 8), "starter_tools", false, "explore_cap", 16));
        wilds.run(8000).print("G9 no game anywhere").done();
        assertTrue(wilds.held("minecraft:dirt") >= 8, wilds::report);
    }

    @Test
    void aHungryBodyMakesNothingToHuntWithWhereThereIsNothingToHunt() {
        var wilds = new Wilds().tree(8, 8, 5).tree(-8, 8, 5);
        wilds.body("b0", 0, 0).vitals(new Vitals(20, 20, 10, 0));
        wilds.gather("minecraft:dirt", 8).run(6000).print("G9 no food").done();
        assertEquals(Map.of("minecraft:dirt", wilds.held("minecraft:dirt")), wilds.sim.body("b0").inventory().counts(), wilds::report);
    }

    @Test
    void g10OneJoinsAndOneIsBoxedIn() {
        var wilds = new Wilds();
        for (int i = 0; i < 36; i++) wilds.tree(-15 + 6 * (i % 6), 10 + 6 * (i / 6), 5);
        wilds.fill(-1, 63, -1, 1, 66, 1, "minecraft:bedrock").fill(0, 64, 0, 0, 65, 0, "minecraft:air");
        wilds.body("boxed", 0, 0);
        wilds.body("a", 6, 0);
        wilds.gather(LOG, 128);
        for (int i = 0; i < 200; i++) wilds.step();
        SimBody late = wilds.body("late", 8, 2);
        wilds.sim.hub().join(Wilds.JOB, late);
        wilds.run(12_000).print("G10");
        assertEquals("done", wilds.state().get("stop"), wilds::report);
        assertFalse(wilds.broken.getOrDefault("late", List.of()).isEmpty(), wilds::report);
    }

    @Test
    void ironNobodySeesIsLookedFor() {
        var wilds = new Wilds();
        wilds.fill(40, 14, 4, 42, 16, 6, IRON_ORE);
        wilds.body("a", 0, 0, PICKAXE, 4);
        wilds.gather(RAW_IRON, 4).run(12_000).print("iron far").done();
        assertTrue(wilds.held(RAW_IRON) >= 4, wilds::report);
    }

    /**
     * A body down a mine with no iron in view looks for it at the depth it is at, as a player down there would: the
     * search does not send it back up to look from the surface round home, from where iron this deep is out of sight.
     */
    @Test
    void aBodyUndergroundLooksForIronAtItsOwnDepth() {
        var wilds = new Wilds();
        wilds.fill(-1, 10, -1, 1, 12, 1, "minecraft:air");
        wilds.fill(46, 9, -1, 47, 10, 0, IRON_ORE);
        wilds.sim.addBody("a", c(0, 10, 0), new java.util.LinkedHashMap<>(Map.of(PICKAXE, 2)));
        wilds.start(Map.of("want", Map.of(RAW_IRON, 4), "starter_tools", false, "home", List.of(0, GROUND, 0)));
        int highest = 10;
        for (int i = 0; i < 20_000 && wilds.running(); i++) {
            wilds.step();
            highest = Math.max(highest, wilds.sim.bodies().getFirst().pose().cell().y());
        }
        wilds.print("iron at depth").done();
        assertTrue(wilds.held(RAW_IRON) >= 4, wilds::report);
        assertTrue(highest < 30, "climbed to y=" + highest);
    }

    /**
     * A body down a mine that wants logs looks for trees where trees grow: it climbs out and looks round home on the
     * surface, as a player would and as Python's explore did (surface rings, climbing out first). Looking at its own
     * depth is only for what lies underground.
     */
    @Test
    void aBodyUndergroundLooksForTreesOnTheSurface() {
        var wilds = new Wilds().tree(40, -2, 5).tree(42, 3, 5).tree(38, 6, 5);
        wilds.fill(-1, 10, -1, 1, 12, 1, "minecraft:air");
        wilds.sim.addBody("a", c(0, 10, 0), new java.util.LinkedHashMap<>(Map.of(PICKAXE, 1)));
        wilds.start(Map.of("want", Map.of(LOG, 4), "starter_tools", false, "home", List.of(0, GROUND, 0)));
        int highest = climb(wilds, 30_000);
        wilds.print("logs from below").done();
        assertTrue(wilds.held(LOG) >= 4, wilds::report);
        assertTrue(highest >= GROUND, "never climbed out: highest y=" + highest);
    }

    /** A body at the foot of the shaft it dug, iron beside it, its stone pickaxe three uses from breaking. */
    private static SimBody inAShaft(Wilds wilds, Map<String, Integer> held) {
        wilds.fill(0, 20, 0, 0, 63, 0, "minecraft:air");
        wilds.fill(2, 20, -1, 3, 21, 1, IRON_ORE);
        var items = new java.util.LinkedHashMap<>(held);
        items.put(PICKAXE, 1);
        SimBody body = wilds.sim.addBody("a", c(0, 20, 0), items);
        for (int i = 0; i < 128; i++) body.items().wear(PICKAXE);
        return body;
    }

    /** The highest the body stood while the job ran. */
    private static int climb(Wilds wilds, int ticks) {
        int highest = Integer.MIN_VALUE;
        for (int i = 0; i < ticks && wilds.running(); i++) {
            wilds.step();
            highest = Math.max(highest, wilds.sim.bodies().getFirst().pose().cell().y());
        }
        return highest;
    }

    /**
     * Its pickaxe breaks down the shaft and it holds a table and wood: as a player would, it makes a new one down
     * there and mines on, without climbing out.
     */
    @Test
    void aBodyInAShaftWithWoodMakesItsNewPickaxeDownThere() {
        var wilds = new Wilds();
        inAShaft(wilds, Map.of(TABLE, 1, LOG, 4));
        wilds.start(Map.of("want", Map.of(RAW_IRON, 10), "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0));
        int highest = climb(wilds, 30_000);
        wilds.print("shaft, wood held").done();
        assertTrue(wilds.held(RAW_IRON) >= 10, wilds::report);
        assertTrue(highest < 40, "climbed to y=" + highest);
    }

    /**
     * Its pickaxe breaks down the shaft and it holds no wood: it climbs out to the trees, makes a new one and comes
     * back down for the rest, as a player would.
     */
    @Test
    void aBodyInAShaftItDugClimbsOutWhenTheToolBreaks() {
        var wilds = flatWithTrees();
        inAShaft(wilds, Map.of(COBBLE, 40)); // what it dug on the way down
        wilds.start(Map.of("want", Map.of(RAW_IRON, 10), "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0));
        int highest = climb(wilds, 60_000);
        wilds.print("shaft, no wood").done();
        assertTrue(wilds.held(RAW_IRON) >= 10, wilds::report);
        assertTrue(highest >= GROUND, "never climbed out: highest y=" + highest);
    }

    @Test
    void whereThereIsNoIronTheSearchEnds() {
        var ticks = new long[4];
        for (int bodies = 1; bodies <= 3; bodies++) {
            var wilds = new Wilds();
            bodies(wilds, bodies, "minecraft:diamond_pickaxe", 2); // the search is timed, not a climb with bare hands
            wilds.start(Map.of("want", Map.of(RAW_IRON, 96), "starter_tools", false, "explore_cap", 32)).run(40_000).print("no iron");
            assertEquals("missing", wilds.state().get("stop"), wilds::report);
            ticks[bodies] = wilds.sim.tick();
        }
        // They look in different places, and none looks where another has. Each digs its own way down and up again.
        assertTrue(ticks[2] * 4 <= ticks[1] * 3 && ticks[3] * 5 <= ticks[1] * 3, () -> java.util.Arrays.toString(ticks));
    }

    @Test
    void aDropThatFallsIntoACaveOrWaterIsFetched() {
        var cave = new Wilds();
        cave.fill(3, 50, -4, 12, 60, 4, "minecraft:air");
        cave.put(6, 61, 0, IRON_ORE).put(6, 62, 0, "minecraft:air").put(6, 63, 0, "minecraft:air");
        cave.body("a", 0, 0, PICKAXE, 1);
        cave.gather(RAW_IRON, 1).run(4000).print("drop in cave").done();

        var pond = new Wilds();
        pond.fill(4, 60, -3, 10, 63, 3, WATER);
        pond.put(7, 66, 0, IRON_ORE).put(7, 65, 0, "minecraft:air");
        pond.fill(3, 64, 0, 3, 66, 0, STONE);
        pond.body("a", 0, 0, PICKAXE, 1);
        pond.gather(RAW_IRON, 1).run(4000).print("drop in water").done();
    }
}
