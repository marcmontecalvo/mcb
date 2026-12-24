package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.job.WalkThenAct;
import com.vulpine.mcb.core.world.Box;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BodyOpsTest {
    private static final String STONE = T.STONE;
    private static final String DIRT = T.DIRT;
    private static final String IRON_SHOVEL = "minecraft:iron_shovel";
    private static final Vitals HUNGRY = new Vitals(20, 20, 6, 0);

    private static void failed(Action a, String reason) {
        assertEquals(Action.Status.FAILED, a.status());
        assertEquals(reason, a.reason());
    }

    private static void done(Action a) {
        assertEquals(Action.Status.DONE, a.status(), a.reason() + " " + a.detail());
    }

    // --- breakBlock

    @Test
    void breakingDirtWithAnIronShovelTakesNineBodyTicks() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(IRON_SHOVEL, 1));
        Action a = b.breakBlock(c(2, 1, 0));
        assertEquals("breakBlock", b.currentOp());
        assertTrue(b.busy());
        T.steps(sim, 8);
        assertEquals(Action.Status.RUNNING, a.status());
        sim.step();
        done(a);
        assertEquals("minecraft:air", sim.world().state(c(2, 1, 0)));
        assertEquals(1, b.items().count(DIRT));
        assertEquals("broke minecraft:dirt with minecraft:iron_shovel in 9 ticks", a.detail());
        assertFalse(b.busy());
    }

    @Test
    void aBreakStartedInTheJobTickIsSeenByTheJobNineTicksLater() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(IRON_SHOVEL, 1));
        Action[] h = new Action[1];
        long[] doneSeen = {-1};
        long[] settledAt = {-1};
        sim.start(new T.ProbeJob("j", t -> {
            if (h[0] == null) h[0] = b.breakBlock(c(2, 1, 0));
            else if (h[0].status().terminal() && doneSeen[0] < 0) doneSeen[0] = t;
        }));
        sim.world().listen((cell, was, now) -> {
            if (cell.equals(c(2, 1, 0)) && settledAt[0] < 0) settledAt[0] = sim.tick();
        });
        sim.runUntil(s -> doneSeen[0] >= 0, 50);
        assertEquals(9, settledAt[0]); // phase 4 of tick t+8 with t = 1
        assertEquals(10, doneSeen[0]); // the job sees DONE at t+9
    }

    @Test
    void theBestCarriedToolBreaksFastest() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:diamond_pickaxe", 1, "minecraft:golden_pickaxe", 1, DIRT, 3));
        Action a = b.breakBlock(c(2, 1, 0));
        T.run(sim, a, 100);
        assertTrue(a.detail().startsWith("broke minecraft:stone with minecraft:golden_pickaxe in "), a.detail());
        assertEquals(1, b.items().count("minecraft:cobblestone"));
    }

    @Test
    void equalToolsTieBreakOnTheHeldItemThenItemId() {
        Simulation sim = T.flat();
        sim.world().fill(new Box(c(2, 1, 0), c(3, 1, 0)), DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(IRON_SHOVEL, 1, "minecraft:wooden_shovel", 1));
        Action first = b.breakBlock(c(2, 1, 0));
        T.run(sim, first, 100);
        assertTrue(first.detail().contains("minecraft:iron_shovel"), first.detail());
        done(b.equip("minecraft:wooden_shovel"));
        assertEquals("minecraft:wooden_shovel", b.held());
        Action second = b.breakBlock(c(3, 1, 0));
        T.run(sim, second, 100);
        assertTrue(second.detail().contains("minecraft:wooden_shovel"), second.detail());
    }

    @Test
    void breakingWithBareHandsWhenNothingBetterIsCarried() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 4));
        Action a = b.breakBlock(c(2, 1, 0));
        int ticks = T.run(sim, a, 100);
        assertEquals(sim.costs().breakTicks(DIRT, null), ticks);
        assertTrue(a.detail().contains("with hand"), a.detail());
    }

    @Test
    void askedToDigByHandItWearsNothingThoughABetterToolIsCarried() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(IRON_SHOVEL, 1));
        Action a = b.breakBlock(c(2, 1, 0), Body.BARE_HAND);
        int ticks = T.run(sim, a, 100);
        assertEquals(sim.costs().breakTicks(DIRT, null), ticks);
        assertTrue(a.detail().contains("with hand"), a.detail());
        assertEquals(List.of(250), b.inventory().uses(IRON_SHOVEL), "the shovel is as new");
    }

    /** As the live body does: a tool no better than the hand is not picked, though it is the one held. */
    @Test
    void aHeldToolNoBetterThanTheHandIsNotWorn() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:iron_pickaxe", 1));
        done(b.equip("minecraft:iron_pickaxe"));
        Action a = b.breakBlock(c(2, 1, 0));
        T.run(sim, a, 100);
        assertTrue(a.detail().contains("with hand"), a.detail());
        assertEquals(List.of(250), b.inventory().uses("minecraft:iron_pickaxe"), "the pickaxe is as new");
    }

    @Test
    void breakReasonsInOrder() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        failed(b.breakBlock(c(2, 1, 0)), "nothing_to_break");
        sim.world().set(c(2, 1, 0), "minecraft:water");
        failed(b.breakBlock(c(2, 1, 0)), "nothing_to_break");
        sim.world().set(c(2, 1, 0), "minecraft:cave_air");
        failed(b.breakBlock(c(2, 1, 0)), "nothing_to_break");
        sim.world().set(c(2, 0, 4), "minecraft:bedrock");
        failed(b.breakBlock(c(2, 0, 4)), "unbreakable");
        sim.world().set(c(30, 1, 0), DIRT);
        failed(b.breakBlock(c(30, 1, 0)), "out_of_reach");
        sim.world().set(c(2, 1, 0), STONE);
        sim.world().set(c(3, 1, 0), DIRT);
        sim.world().set(c(3, 2, 0), STONE);
        sim.world().set(c(2, 2, 0), STONE);
        failed(b.breakBlock(c(3, 1, 0)), "no_line_of_sight");
        assertEquals(6, sim.result().bodies().get("a").actions());
        assertEquals(6, sim.result().bodies().get("a").failures().values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void anUnloadedCellHasNothingToBreak() {
        SimWorld w = new SimWorld(new Box(c(0, 0, 0), c(5, 5, 5)));
        w.fill(new Box(c(0, 0, 0), c(5, 0, 5)), STONE);
        Simulation sim = new Simulation(w);
        SimBody b = sim.addBody("a", c(1, 1, 1));
        failed(b.breakBlock(c(9, 1, 1)), "nothing_to_break");
    }

    @Test
    void aBreakIsDoneWhenTheCellTurnsToAirMeanwhile() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.breakBlock(c(2, 1, 0));
        T.steps(sim, 3);
        sim.world().set(c(2, 1, 0), T.AIR);
        sim.step();
        done(a);
        assertEquals(0, b.items().count(DIRT));
        assertFalse(b.busy());
    }

    @Test
    void aDropThatDoesNotFitIsLostAndSaid() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), DIRT);
        Map<String, Integer> full = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 36; i++) full.put("minecraft:filler_" + i, 1);
        SimBody b = sim.addBody("a", c(0, 1, 0), full);
        // 36 single-item stacks of unknown kinds: the bag is full
        assertEquals(0, b.items().freeSlots());
        Action a = b.breakBlock(c(2, 1, 0));
        T.run(sim, a, 100);
        done(a);
        assertEquals(0, b.items().count(DIRT));
        assertTrue(a.detail().contains("lost"), a.detail());
    }

    @Test
    void aBlockThatDropsNothingJustGoesAway() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), "minecraft:short_grass");
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.breakBlock(c(2, 1, 0));
        T.run(sim, a, 100);
        done(a);
        assertTrue(b.inventory().counts().isEmpty());
        assertEquals("minecraft:air", sim.world().state(c(2, 1, 0)));
    }

    @Test
    void aSecondActionWhileBreakingIsBusy() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 1));
        b.breakBlock(c(2, 1, 0));
        failed(b.placeBlock(c(1, 1, 0), STONE), "busy");
        failed(b.equip(STONE), "busy");
        failed(b.eat(), "busy");
        failed(b.craft("minecraft:stick", 1, null), "busy");
        failed(b.useBlock(c(1, 1, 0), null), "busy");
        failed(b.container(c(1, 1, 0), ContainerOp.PEEK, Map.of()), "busy");
        failed(b.breakBlock(c(2, 1, 0)), "busy");
        failed(b.goTo(Goal.standOn(c(3, 1, 0))), "busy");
        assertEquals(1, b.items().count(STONE));
    }

    @Test
    void walkThenBreakDrivenThroughAJobGivesTheDrop() {
        Simulation sim = T.flat();
        sim.world().set(c(9, 1, 0), DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(IRON_SHOVEL, 1));
        sim.start(new T.TaskJob("j", new WalkThenAct(b, Goal.reachToBreak(c(9, 1, 0)), x -> x.breakBlock(c(9, 1, 0)))));
        SimResult r = sim.runJobs(300);
        assertEquals("DONE", r.jobs().get("j"));
        assertEquals(1, b.items().count(DIRT));
        assertEquals("minecraft:air", sim.world().state(c(9, 1, 0)));
        assertTrue(r.bodies().get("a").walkedBlocks() > 3);
        assertTrue(r.bodies().get("a").acting() >= 9);
    }

    // --- placeBlock

    @Test
    void placingDebitsOneItemAndSetsTheState() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 2));
        Action a = b.placeBlock(c(1, 1, 0), "stone");
        done(a);
        assertEquals(STONE, sim.world().state(c(1, 1, 0)));
        assertEquals(1, b.items().count(STONE));
        assertEquals(1, b.inventory().count(STONE));
    }

    @Test
    void placeReasonsInOrder() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 5));
        failed(b.placeBlock(c(1, 1, 0), "minecraft:stone[bad"), "invalid_state");
        failed(b.placeBlock(c(1, 1, 0), "minecraft:oak_planks"), "missing_item");
        failed(b.placeBlock(c(30, 1, 0), STONE), "out_of_reach");
        sim.world().set(c(2, 1, 0), STONE);
        sim.world().set(c(2, 2, 0), STONE);
        failed(b.placeBlock(c(3, 1, 0), STONE), "no_line_of_sight");
        failed(b.placeBlock(c(2, 1, 0), STONE), "occupied");
        failed(b.placeBlock(c(0, 1, 0), STONE), "entity_in_way");
        failed(b.placeBlock(c(0, 2, 0), STONE), "entity_in_way");
        failed(b.placeBlock(c(1, 3, 1), STONE), "no_support_face");
        assertEquals(5, b.items().count(STONE));
    }

    @Test
    void anotherBodyOrPersonIsInTheWay() {
        Simulation sim = T.flat();
        sim.addBody("other", c(1, 1, 0));
        sim.addHuman(SimHuman.scripted("p", c(1, 1, 2)));
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 5));
        failed(b.placeBlock(c(1, 1, 0), STONE), "entity_in_way");
        failed(b.placeBlock(c(1, 1, 2), STONE), "entity_in_way");
    }

    @Test
    void anUnloadedPlaceTargetCountsAsOccupied() {
        SimWorld w = new SimWorld(new Box(c(0, 0, 0), c(5, 5, 5)));
        w.fill(new Box(c(0, 0, 0), c(5, 0, 5)), STONE);
        Simulation sim = new Simulation(w);
        SimBody b = sim.addBody("a", c(3, 1, 3), T.items(STONE, 1));
        failed(b.placeBlock(c(6, 1, 3), STONE), "occupied");
    }

    @Test
    void waterAndReplaceablePlantsCanBePlacedInto() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 9));
        for (String plant : List.of("minecraft:water", "minecraft:short_grass", "minecraft:tall_grass[half=lower]",
            "minecraft:fern", "minecraft:dead_bush", "minecraft:vine", "minecraft:cave_air", "minecraft:snow[layers=1]")) {
            sim.world().set(c(1, 1, 0), plant);
            Action placed = b.placeBlock(c(1, 1, 0), STONE);
            assertEquals(Action.Status.DONE, placed.status(), plant + ": " + placed.reason() + " " + placed.detail());
            sim.world().set(c(1, 1, 0), T.AIR);
        }
        sim.world().set(c(1, 1, 0), "minecraft:snow[layers=2]");
        failed(b.placeBlock(c(1, 1, 0), STONE), "occupied");
        // Lava is in vanilla's #replaceable: a block goes straight into it.
        sim.world().set(c(1, 1, 0), "minecraft:lava");
        done(b.placeBlock(c(1, 1, 0), STONE));
    }

    @Test
    void aSlabHalfTakesTheSameSlabAsADoubleWithoutASupportFace() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:oak_slab", 4));
        sim.world().set(c(1, 1, 1), "minecraft:oak_slab[type=bottom]");
        done(b.placeBlock(c(1, 1, 1), "minecraft:oak_slab[type=double]"));
        assertEquals("minecraft:oak_slab[type=double]", sim.world().state(c(1, 1, 1)));
        sim.world().set(c(1, 3, 1), "minecraft:oak_slab[type=top]");
        done(b.placeBlock(c(1, 3, 1), "minecraft:oak_slab[type=double]"));
        sim.world().set(c(1, 3, 1), "minecraft:oak_slab[type=bottom]");
        failed(b.placeBlock(c(1, 3, 1), "minecraft:oak_slab[type=top]"), "occupied");
        sim.world().set(c(1, 3, 1), "minecraft:oak_slab[type=bottom]");
        failed(b.placeBlock(c(1, 3, 1), "minecraft:stone"), "missing_item");
    }

    @Test
    void aNeighbourGivesASupportFaceOnlyWhenThatFaceIsVisible() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 4));
        sim.world().set(c(2, 3, 0), STONE);
        failed(b.placeBlock(c(2, 3, 1), STONE), "no_line_of_sight");
        done(b.placeBlock(c(1, 3, 0), STONE));
        sim.world().set(c(2, 1, 2), STONE);
        done(b.placeBlock(c(2, 2, 2), STONE));
    }

    @Test
    void theOtherHalfOfABedOrATallFlowerComesWithTheFirst() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:red_bed", 2, "minecraft:lilac", 1));
        done(b.placeBlock(c(2, 1, 0), "minecraft:red_bed[facing=south,occupied=false,part=foot]"));
        assertEquals("minecraft:red_bed[facing=south,occupied=false,part=head]", sim.world().state(c(2, 1, 1)));
        sim.world().set(c(-2, 1, 1), STONE);
        failed(b.placeBlock(c(-2, 1, 0), "minecraft:red_bed[facing=south,occupied=false,part=foot]"), "no_support_face");
        done(b.placeBlock(c(2, 1, -1), "minecraft:lilac[half=lower]"));
        assertEquals("minecraft:lilac[half=upper]", sim.world().state(c(2, 2, -1)));
    }

    // --- useBlock

    @Test
    void doorsToggleBothHalves() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        sim.world().set(c(2, 1, 0), "minecraft:oak_door[half=lower,open=false,facing=north]");
        sim.world().set(c(2, 2, 0), "minecraft:oak_door[half=upper,open=false,facing=north]");
        done(b.useBlock(c(2, 1, 0), null));
        assertEquals("true", com.vulpine.mcb.core.world.BlockState.property(sim.world().state(c(2, 1, 0)), "open"));
        assertEquals("true", com.vulpine.mcb.core.world.BlockState.property(sim.world().state(c(2, 2, 0)), "open"));
        done(b.useBlock(c(2, 2, 0), null));
        assertEquals("false", com.vulpine.mcb.core.world.BlockState.property(sim.world().state(c(2, 1, 0)), "open"));
        assertEquals("false", com.vulpine.mcb.core.world.BlockState.property(sim.world().state(c(2, 2, 0)), "open"));
    }

    @Test
    void aDoorWithoutItsOtherHalfTogglesAlone() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        sim.world().set(c(2, 1, 0), "minecraft:oak_door[half=lower,open=false]");
        done(b.useBlock(c(2, 1, 0), null));
        assertEquals("true", com.vulpine.mcb.core.world.BlockState.property(sim.world().state(c(2, 1, 0)), "open"));
        assertEquals("minecraft:air", sim.world().state(c(2, 2, 0)));
    }

    @Test
    void trapdoorsAndGatesToggleAndOtherBlocksAreNotUsable() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:bone_meal", 1));
        sim.world().set(c(2, 1, 0), "minecraft:oak_trapdoor[open=false]");
        sim.world().set(c(2, 1, 1), "minecraft:oak_fence_gate[open=true]");
        done(b.useBlock(c(2, 1, 0), null));
        assertEquals("true", com.vulpine.mcb.core.world.BlockState.property(sim.world().state(c(2, 1, 0)), "open"));
        done(b.useBlock(c(2, 1, 1), null));
        assertEquals("false", com.vulpine.mcb.core.world.BlockState.property(sim.world().state(c(2, 1, 1)), "open"));
        sim.world().set(c(2, 1, 2), DIRT);
        failed(b.useBlock(c(2, 1, 2), null), "not_usable");
        failed(b.useBlock(c(2, 1, 2), "minecraft:bone_meal"), "no_effect");
        assertEquals(DIRT, sim.world().state(c(2, 1, 2)));
        failed(b.useBlock(c(2, 1, 2), "minecraft:flint_and_steel"), "missing_item");
        sim.world().set(c(30, 1, 2), DIRT);
        failed(b.useBlock(c(30, 1, 2), null), "out_of_reach");
    }

    // --- container

    private static Simulation chestWorld() {
        Simulation sim = T.flat();
        sim.world().putContainer(c(2, 1, 0), "minecraft:chest", T.items(DIRT, 10, "minecraft:diamond", 2));
        return sim;
    }

    @Test
    void peekReturnsTheContents() {
        Simulation sim = chestWorld();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.container(c(2, 1, 0), ContainerOp.PEEK, Map.of());
        done(a);
        assertEquals(Map.of(DIRT, 10, "minecraft:diamond", 2), a.items());
    }

    @Test
    void aMissingLineLeavesEarlierWithdrawalsInPlace() {
        Simulation sim = chestWorld();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action ok = b.container(c(2, 1, 0), ContainerOp.WITHDRAW, T.items(DIRT, 4, "minecraft:diamond", 1));
        done(ok);
        assertEquals(Map.of(DIRT, 6, "minecraft:diamond", 1), ok.items());
        assertEquals(4, b.items().count(DIRT));
        // the live body moves the lines in item id order, whatever order they are given in
        Action lack = b.container(c(2, 1, 0), ContainerOp.WITHDRAW, T.items(DIRT, 20, "minecraft:diamond", 1));
        failed(lack, "missing_item");
        assertEquals(Map.of("minecraft:diamond", 1), lack.moved());
        assertEquals(2, b.items().count("minecraft:diamond"));
        assertEquals(4, b.items().count(DIRT));
        assertEquals(6, sim.world().container(c(2, 1, 0)).orElseThrow().count(DIRT));
        // zero counts are ignored
        done(b.container(c(2, 1, 0), ContainerOp.WITHDRAW, T.items(DIRT, 0)));
    }

    @Test
    void aFullBagStopsTheWithdrawalAfterTheFirstItemFits() {
        Simulation sim = chestWorld();
        Map<String, Integer> bag = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 35; i++) bag.put("minecraft:filler_" + i, 1);
        SimBody b = sim.addBody("a", c(0, 1, 0), bag);
        failed(b.container(c(2, 1, 0), ContainerOp.WITHDRAW, T.items(DIRT, 4, "minecraft:diamond", 1)), "inventory_full");
        assertEquals(1, b.items().count("minecraft:diamond"));
        assertEquals(0, b.items().count(DIRT));
        assertEquals(10, sim.world().container(c(2, 1, 0)).orElseThrow().count(DIRT));
        done(b.container(c(2, 1, 0), ContainerOp.WITHDRAW, T.items("minecraft:diamond", 1)));
    }

    @Test
    void depositsReportTheCountsAndRefuseMissingItems() {
        Simulation sim = chestWorld();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 7));
        Action ok = b.container(c(2, 1, 0), ContainerOp.DEPOSIT, T.items(STONE, 3));
        done(ok);
        assertEquals(3, ok.items().get(STONE));
        assertEquals(Map.of(STONE, 3), ok.moved());
        assertEquals(4, b.items().count(STONE));
        failed(b.container(c(2, 1, 0), ContainerOp.DEPOSIT, T.items(STONE, 9)), "missing_item");
        failed(b.container(c(2, 1, 0), ContainerOp.DEPOSIT, T.items("minecraft:diamond", 1)), "missing_item");
        // a chest with all 27 slots taken
        sim.world().putContainer(c(2, 1, 1), "minecraft:chest", Map.of());
        SimInventory chest = sim.world().container(c(2, 1, 1)).orElseThrow();
        for (int i = 0; chest.freeSlots() > 0; i++) chest.add("minecraft:filler_" + i, 1);
        failed(b.container(c(2, 1, 1), ContainerOp.DEPOSIT, T.items(STONE, 4, DIRT, 0)), "container_full");
        assertEquals(4, b.items().count(STONE));
    }

    @Test
    void aHopperOrADispenserIsLoadedLikeAChest() {
        Simulation sim = chestWorld();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 700));
        sim.world().set(c(1, 1, 1), "minecraft:dispenser[facing=up,triggered=false]");
        Action some = b.container(c(1, 1, 1), ContainerOp.DEPOSIT, T.items(STONE, 7));
        done(some);
        assertEquals(Map.of(STONE, 7), some.items());
        failed(b.container(c(1, 1, 1), ContainerOp.DEPOSIT, T.items(STONE, 600)), "container_full");
        assertEquals(700 - 9 * 64, b.items().count(STONE));
        done(b.container(c(1, 1, 1), ContainerOp.WITHDRAW, T.items(STONE, 9 * 64)));
        sim.world().set(c(1, 1, 1), "minecraft:furnace[facing=north,lit=false]");
        failed(b.container(c(1, 1, 1), ContainerOp.PEEK, Map.of()), "not_a_container"); // its slots are not alike
    }

    @Test
    void containerReasons() {
        Simulation sim = chestWorld();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        failed(b.container(c(0, 1, 3), ContainerOp.PEEK, Map.of()), "not_a_container");
        sim.world().putContainer(c(30, 1, 0), "minecraft:chest", Map.of());
        failed(b.container(c(30, 1, 0), ContainerOp.PEEK, Map.of()), "out_of_reach");
    }

    @Test
    void withdrawnItemsLandWhereTheLiveBodyPutsThem() {
        Simulation sim = chestWorld();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        // a part of a stack goes item by item into the first free main slot, a whole stack is shift-clicked
        done(b.container(c(2, 1, 0), ContainerOp.WITHDRAW, T.items(DIRT, 4)));
        assertEquals(DIRT, b.items().at(9).item());
        done(b.container(c(2, 1, 0), ContainerOp.WITHDRAW, T.items("minecraft:diamond", 2)));
        assertEquals("minecraft:diamond", b.items().at(8).item());
    }

    @Test
    void aBagOfPartialStacksIsFullWhateverTheCountsWouldPackTo() {
        Simulation sim = chestWorld();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        for (int i = 0; i < SimInventory.BODY_SLOTS; i++) b.items().put(i, STONE, 1);
        assertEquals(36, b.items().count(STONE));
        failed(b.container(c(2, 1, 0), ContainerOp.WITHDRAW, T.items(DIRT, 4)), "inventory_full");
        assertEquals(0, b.items().count(DIRT));
        // it still takes what joins a partial stack
        sim.world().putContainer(c(2, 1, 1), "minecraft:chest", T.items(STONE, 5));
        done(b.container(c(2, 1, 1), ContainerOp.WITHDRAW, T.items(STONE, 5)));
        assertEquals(41, b.items().count(STONE));
    }

    // --- craft, equip, eat

    @Test
    void aCraftedStackIsShiftClickedIntoTheLastHotbarSlot() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:oak_log", 1));
        done(b.craft("minecraft:oak_planks", 1, null));
        assertEquals("minecraft:oak_planks", b.items().at(8).item());
        assertEquals(4, b.items().at(8).count());
        assertEquals(null, b.items().at(0), "the log is gone from its slot");
    }

    @Test
    void aCraftMayUseTheSlotItsLastIngredientFreed() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        for (int i = 0; i < SimInventory.BODY_SLOTS - 1; i++) b.items().put(i, STONE, 1);
        b.items().put(35, "minecraft:oak_log", 1);
        done(b.craft("minecraft:oak_planks", 1, null));
        assertEquals(4, b.items().count("minecraft:oak_planks"));
        assertEquals("minecraft:oak_planks", b.items().at(35).item());
    }

    @Test
    void aCraftWithNoSlotLeftForItsResultIsRefusedWhateverTheCountsWouldPackTo() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        for (int i = 0; i < SimInventory.BODY_SLOTS - 1; i++) b.items().put(i, STONE, 1);
        b.items().put(35, "minecraft:oak_log", 2);
        failed(b.craft("minecraft:oak_planks", 1, null), "inventory_full");
        assertEquals(2, b.items().count("minecraft:oak_log"));
    }

    @Test
    void craftingPlanksAndSticks() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:oak_log", 2));
        done(b.craft("minecraft:oak_planks", 2, null));
        assertEquals(0, b.items().count("minecraft:oak_log"));
        assertEquals(8, b.items().count("minecraft:oak_planks"));
        done(b.craft("stick", 1, null));
        assertEquals(6, b.items().count("minecraft:oak_planks"));
        assertEquals(4, b.items().count("minecraft:stick"));
        Action some = b.craft("minecraft:stick", 4, null);
        done(some); // as live: what the ingredients make
        assertEquals("crafted_items=12 missing_ingredients", some.detail());
        assertEquals(16, b.items().count("minecraft:stick"));
        failed(b.craft("minecraft:stick", 1, null), "missing_ingredients");
        failed(b.craft("minecraft:stick", 0, null), "invalid_times");
        failed(b.craft("minecraft:stick", 257, null), "invalid_times");
    }

    @Test
    void craftReasons() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), "minecraft:crafting_table");
        sim.world().set(c(2, 1, 1), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:oak_planks", 10, "minecraft:diamond", 1));
        failed(b.craft("minecraft:no_such_thing", 1, null), "unknown_recipe");
        failed(b.craft("minecraft:stone", 1, null), "unknown_recipe"); // smelted, not crafted
        failed(b.craft("minecraft:chest", 1, null), "no_table");
        failed(b.craft("minecraft:chest", 1, c(2, 1, 1)), "no_table");
        failed(b.craft("minecraft:chest", 1, c(30, 1, 1)), "no_table");
        sim.world().set(c(30, 1, 1), "minecraft:crafting_table");
        failed(b.craft("minecraft:chest", 1, c(30, 1, 1)), "out_of_reach");
        sim.world().fill(new Box(c(1, 1, -1), c(1, 3, 1)), STONE); // a table is used without seeing it
        done(b.craft("minecraft:chest", 1, c(2, 1, 0)));
        assertEquals(1, b.items().count("minecraft:chest"));
        failed(b.craft("minecraft:chest", 1, c(2, 1, 0)), "missing_ingredients");
        // a 2x2 recipe ignores the table argument
        done(b.craft("minecraft:stick", 1, c(2, 1, 1)));
    }

    @Test
    void craftOutputThatDoesNotFitIsRefusedWholly() {
        Simulation sim = T.flat();
        Map<String, Integer> bag = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 34; i++) bag.put("minecraft:filler_" + i, 1);
        bag.put("minecraft:oak_log", 1);
        // the log's slot frees up, so 4 planks fit
        done(sim.addBody("a", c(0, 1, 0), bag).craft("minecraft:oak_planks", 1, null));
        Map<String, Integer> full = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 35; i++) full.put("minecraft:filler_" + i, 1);
        full.put("minecraft:birch_log", 2);
        SimBody f = sim.addBody("f", c(5, 1, 0), full);
        failed(f.craft("minecraft:birch_planks", 1, null), "inventory_full");
        assertEquals(2, f.items().count("minecraft:birch_log"));
    }

    @Test
    void equipPutsTheItemInTheSelectedHotbarSlotAsTheLiveBodyDoes() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        b.items().put(20, "minecraft:iron_pickaxe", 1);
        done(b.equip("minecraft:iron_pickaxe"));
        assertEquals(0, b.items().selected());
        assertEquals("minecraft:iron_pickaxe", b.items().at(0).item());
        assertEquals(null, b.items().at(20));
    }

    @Test
    void aBreakWearsTheCopyItHoldsNotTheFirstWornOne() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        b.items().put(5, "minecraft:iron_pickaxe", 1);
        b.items().put(12, "minecraft:iron_pickaxe", 1, 100);
        T.run(sim, b.breakBlock(c(2, 1, 0)), 100);
        assertEquals(1, b.items().at(5).wear(), "the lowest copy is the one equipped");
        assertEquals(100, b.items().at(12).wear());
    }

    @Test
    void aBreakWithAnAskedToolHoldsThatToolToo() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        b.items().put(1, "minecraft:iron_pickaxe", 1, 100);
        b.items().put(2, "minecraft:iron_pickaxe", 1);
        T.run(sim, b.breakBlock(c(2, 1, 0), "minecraft:iron_pickaxe"), 100);
        assertEquals(101, b.items().at(1).wear());
        assertEquals(0, b.items().at(2).wear());
        assertEquals(1, b.items().selected());
    }

    @Test
    void aCraftingBatchStopsWhereTheResultHasNoRoomAndSaysSo() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        for (int i = 0; i < SimInventory.BODY_SLOTS - 2; i++) b.items().put(i, STONE, 1);
        b.items().put(34, "minecraft:oak_planks", 6);
        b.items().put(35, "minecraft:stick", 60);
        Action batch = b.craft("minecraft:stick", 3, null);
        done(batch);
        assertEquals("crafted_items=4 inventory_full", batch.detail(), "as live: what fitted, then the reason");
        assertEquals(4, b.items().count("minecraft:oak_planks"), "the failed second craft took nothing");
        assertEquals(64, b.items().count("minecraft:stick"));
    }

    @Test
    void craftHonorsExactUsesAndRefusesWrongVariant() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:birch_planks", 5, "minecraft:oak_planks", 4));
        done(b.craft("minecraft:stick", 1, null, Map.of("minecraft:oak_planks", 2)));
        assertEquals(5, b.items().count("minecraft:birch_planks"));
        assertEquals(2, b.items().count("minecraft:oak_planks"));
        assertEquals(4, b.items().count("minecraft:stick"));

        SimBody onlyBirch = sim.addBody("b", c(3, 1, 0), T.items("minecraft:birch_planks", 4));
        failed(onlyBirch.craft("minecraft:stick", 1, null, Map.of("minecraft:oak_planks", 2)), "missing_ingredients");
        assertEquals(4, onlyBirch.items().count("minecraft:birch_planks"));
    }

    @Test
    void equipAndEat() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:cooked_beef", 2, "minecraft:apple", 1, STONE, 1))
            .vitals(HUNGRY);
        failed(b.equip("minecraft:diamond"), "missing_item");
        done(b.equip("stone"));
        assertEquals(STONE, b.held());
        Action a = b.eat();
        assertEquals("eat", b.currentOp());
        T.steps(sim, 31);
        assertEquals(Action.Status.RUNNING, a.status());
        sim.step();
        done(a);
        assertEquals(1, b.items().count("minecraft:cooked_beef"), "the most nourishing food");
        assertEquals(1, b.items().count("minecraft:apple"));
        SimBody hungry = sim.addBody("h", c(4, 1, 0)).vitals(HUNGRY);
        failed(hungry.eat(), "no_food");
    }

    @Test
    void cancellingAnEatKeepsTheFood() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:bread", 1)).vitals(HUNGRY);
        Action a = b.eat();
        T.steps(sim, 5);
        b.cancel();
        failed(a, "cancelled");
        assertEquals(1, b.items().count("minecraft:bread"));
        assertEquals(HUNGRY, b.vitals());
    }

    @Test
    void cancellingABreakLeavesTheBlock() {
        Simulation sim = T.flat();
        sim.world().set(c(2, 1, 0), DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.breakBlock(c(2, 1, 0));
        T.steps(sim, 2);
        b.cancel();
        failed(a, "cancelled");
        assertEquals(DIRT, sim.world().state(c(2, 1, 0)));
        assertFalse(b.busy());
        assertEquals(null, b.currentOp());
    }

    @Test
    void heldReadsNullOnceTheItemIsGone() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 1));
        assertEquals(null, b.held());
        b.equip(STONE);
        b.placeBlock(c(1, 1, 0), STONE);
        assertEquals(null, b.held());
    }

    @Test
    void inventoryIsASnapshot() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 70));
        assertEquals(70, b.inventory().count(STONE));
        assertEquals(34, b.inventory().freeSlots());
        assertEquals("a", b.id());
    }
}
