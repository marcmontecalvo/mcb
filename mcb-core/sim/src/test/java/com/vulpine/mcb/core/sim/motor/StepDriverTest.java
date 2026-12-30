package com.vulpine.mcb.core.sim.motor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.Spot;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.nav.StepRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Terrain edits by hand: what is cut and placed, from where, and the code when the world does not allow it. */
class StepDriverTest {
    private static final Spot HERE = new Spot(0, 64, 0), EAST = new Spot(1, 64, 0);
    private static final String SCAFFOLD = "minecraft:scaffolding", COBBLE = "minecraft:cobblestone", AIR = "minecraft:air";

    private final MotorRig rig = new MotorRig().floor(-3, 3).settle();

    private MotorStatus run(StepOrder order) {
        assertEquals("", rig.motors.startStep(order));
        return rig.run(400);
    }

    private static void failed(String reason, MotorStatus status) {
        assertEquals(MotorStatus.State.NEEDS_REPLAN, status.state());
        assertEquals(reason, status.reason());
    }

    private static void ready(MotorStatus status) {
        assertEquals("", status.reason());
        assertEquals(MotorStatus.State.EDITS_READY, status.state());
    }

    private StepOrder cutEast() {
        rig.block(1, 64, 0, "minecraft:dirt").block(1, 65, 0, "minecraft:dirt");
        return MotorRig.step("step", HERE, EAST, List.of(new Cell(1, 64, 0), new Cell(1, 65, 0)), List.of());
    }

    @Test
    void cutsAWayThroughAndReportsWhatItBroke() {
        MotorStatus status = run(cutEast());
        ready(status);
        assertEquals("minecraft:air", rig.state(1, 64, 0));
        assertEquals("minecraft:air", rig.state(1, 65, 0));
        assertEquals(List.of(new Cell(1, 64, 0), new Cell(1, 65, 0)), status.broken());
    }

    @Test
    void aBetterToolCutsFasterAndTheHandStillWorks() {
        StepOrder order = cutEast();
        assertEquals("", rig.motors.startStep(order));
        int hand = ticksToReady();
        rig.give("minecraft:wooden_shovel", 1);
        assertEquals("", rig.motors.startStep(cutEast()));
        assertTrue(ticksToReady() < hand);
    }

    private int ticksToReady() {
        int ticks = 0;
        while (rig.motors.active()) {
            rig.tick();
            ticks++;
        }
        ready(rig.motors.status());
        return ticks;
    }

    @Test
    void bareHandsThroughStoneTakeLongButDoNotRunOutOfTime() {
        rig.block(1, 64, 0, "minecraft:stone").block(1, 65, 0, "minecraft:stone");
        ready(run(MotorRig.step("step", HERE, EAST, List.of(new Cell(1, 64, 0), new Cell(1, 65, 0)), List.of())));
    }

    @Test
    void aPlantInTheLineIsBrokenFirst() {
        rig.block(1, 65, 0, "minecraft:dirt").block(1, 64, 0, "minecraft:dirt").block(0, 65, 0, "minecraft:short_grass");
        ready(run(MotorRig.step("step", HERE, EAST, List.of(new Cell(1, 65, 0), new Cell(1, 64, 0)), List.of())));
    }

    @Test
    void refusesCutsThatAreNotItsToMake() {
        rig.block(1, 64, 0, "minecraft:gold_block");
        failed("native_edit_protected", run(MotorRig.step("step", HERE, EAST, List.of(new Cell(1, 64, 0)), List.of())));
        rig.block(1, 64, 0, "minecraft:crafting_table");
        failed("native_cut_not_permitted", run(MotorRig.step("step", HERE, EAST, List.of(new Cell(1, 64, 0)), List.of())));
        rig.block(1, 64, 0, "minecraft:dirt").block(1, 64, 1, "minecraft:water");
        failed("native_cut_neighbor_unsafe", run(MotorRig.step("step", HERE, EAST, List.of(new Cell(1, 64, 0)), List.of())));
        rig.world.unload(new Cell(1, 64, 0));
        failed("native_edit_geometry_unknown", run(MotorRig.step("step", HERE, EAST, List.of(new Cell(1, 64, 0)), List.of())));
    }

    @Test
    void refusesWhatTheWalkDoesNotAllow() {
        List<Cell> cut = List.of(new Cell(1, 64, 0)), put = List.of(new Cell(1, 63, 0));
        StepRules none = new StepRules(false, false, false, false, 0, 0, Map.of(), 1, 160, List.of(), Set.of(), Set.of());
        assertEquals("native_step_budget", rig.motors.startStep(MotorRig.step("step", HERE, EAST, cut, List.of(), List.of(), null, none)));
        StepRules noStock = new StepRules(true, true, true, false, 8, 8, Map.of(), 1, 160, List.of(), Set.of(), Set.of(new Cell(1, 64, 0)));
        assertEquals("native_step_materials", rig.motors.startStep(MotorRig.step("step", HERE, EAST, List.of(), put, List.of(), null, noStock)));
        assertEquals("native_step_protected_or_bounds",
            rig.motors.startStep(MotorRig.step("step", HERE, EAST, cut, List.of(), List.of(), null, noStock)));
        assertEquals("native_pillar_plan", rig.motors.startStep(MotorRig.step("pillar", HERE, new Spot(0, 65, 0), List.of(),
            List.of(HERE.cell()), List.of(), new Spot(0, 65, 0), noStock)));
        assertEquals("native_step_shape", rig.motors.startStep(MotorRig.step("step", HERE, EAST, List.of(),
            List.of(new Cell(1, 63, 0), new Cell(1, 62, 0)), List.of(new Cell(1, 63, 0), new Cell(1, 62, 0)), null, noStock)));
        assertEquals("native_step_shape", rig.motors.startStep(MotorRig.step("step", HERE, new Spot(2, 64, 0), cut, List.of())));
        assertEquals(MotorStatus.IDLE, rig.motors.status());
    }

    @Test
    void bridgesFromTheEdgeItStandsOn() {
        MotorRig ledge = new MotorRig().floor(-3, 0).give(COBBLE, 2).settle();
        assertEquals("", ledge.motors.startStep(MotorRig.step("step", HERE, EAST, List.of(), List.of(new Cell(1, 63, 0)))));
        MotorStatus status = ledge.run(200);
        ready(status);
        assertEquals(COBBLE, ledge.state(1, 63, 0));
        assertEquals(List.of(new Cell(1, 63, 0)), status.placed());
        assertEquals(1, ledge.items.get(COBBLE));
    }

    /** As the mod's motor: an item kept back takes nothing from another, however much of it there is. */
    @Test
    void keepsEachItemsOwnReserve() {
        StepRules house = new StepRules(true, true, true, true, 8, 8, Map.of(COBBLE, 39, "minecraft:oak_planks", 287), 1, 160,
            List.of(COBBLE, "minecraft:dirt"), Set.of(), Set.of());
        StepOrder up = MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), List.of(new Cell(1, 64, 0)), List.of(), null, house);
        rig.give(COBBLE, 39).give("minecraft:oak_planks", 287);
        failed("native_material_reserve", run(up));
        rig.give("minecraft:dirt", 1);
        ready(run(up));
        assertEquals("minecraft:dirt", rig.state(1, 64, 0));
        assertEquals(39, rig.items.get(COBBLE));
    }

    @Test
    void placesAStepUpOntoTheFloor() {
        rig.give(COBBLE, 1);
        ready(run(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), List.of(new Cell(1, 64, 0)))));
        assertEquals(COBBLE, rig.state(1, 64, 0));
    }

    /** A two-deep hole east, its floor at y 61, and the stack that climbs out of it onto (1, 65, 0). */
    private List<Cell> stack() {
        rig.block(1, 62, 0, AIR).block(1, 63, 0, AIR);
        return List.of(new Cell(1, 62, 0), new Cell(1, 63, 0), new Cell(1, 64, 0));
    }

    @Test
    void aSupportStackIsLaidBottomUpEachLayerStandingBeforeTheNextIsAimed() {
        List<Cell> stack = stack();
        rig.give(COBBLE, 3);
        assertEquals("", rig.motors.startStep(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), stack)));
        List<Cell> laid = new ArrayList<>();
        List<Boolean> sneaking = new ArrayList<>();
        for (int i = 0; i < 600 && rig.motors.active(); i++) {
            rig.tick();
            for (Cell c : stack) {
                if (laid.contains(c) || !rig.state(c.x(), c.y(), c.z()).equals(COBBLE)) continue;
                assertEquals(stack.subList(0, laid.size()), laid, "a layer goes on only once the one under it stands");
                laid.add(c);
                sneaking.add(rig.held.sneak());
            }
            assertEquals(64, rig.player.y(), .01, "the body never slips into the hole");
        }
        MotorStatus status = rig.motors.status();
        ready(status);
        assertEquals(stack, laid);
        assertEquals(stack, status.placed());
        // The low layers are clicked on their top face from the rim, sneaking so the edge holds the body.
        assertEquals(List.of(true, true), sneaking.subList(0, 2));
        assertEquals(0, rig.items.getOrDefault(COBBLE, 0));
    }

    @Test
    void aBodyLeaningOverTheTopLayerStepsBackAndThenPlacesIt() {
        rig.give(COBBLE, 1);
        rig.player.place(1.16, 64, .5);
        ready(run(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), List.of(new Cell(1, 64, 0)))));
        assertEquals(COBBLE, rig.state(1, 64, 0));
        assertTrue(rig.player.x() < .7, "stepped back off the cell before placing it: " + rig.player.x());
    }

    @Test
    void aStackOverTheLimitOrOnAnUnknownBaseIsRefused() {
        List<Cell> stack = stack();
        rig.give(COBBLE, 4).block(1, 61, 0, AIR);
        List<Cell> four = List.of(new Cell(1, 61, 0), stack.get(0), stack.get(1), stack.get(2));
        assertEquals("native_step_shape", rig.motors.startStep(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), four)));
        // A wall beside the cell would hold the block whatever is under it, as it would for a player: take them away.
        rig.block(1, 61, 0, "minecraft:stone").block(1, 62, 1, AIR).block(1, 62, -1, AIR).block(2, 62, 0, AIR)
            .block(0, 62, 0, AIR);
        rig.world.unload(new Cell(1, 61, 0));
        failed("native_edit_geometry_unknown", run(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), stack)));
        assertEquals(AIR, rig.state(1, 62, 0), "nothing is laid on a base it cannot see");
    }

    @Test
    void onAnUnknownBaseTheBodyLeansOutToTheWallUnderItAndLaysTheStackOnThat() {
        List<Cell> stack = stack();
        rig.give(COBBLE, 3).block(1, 62, 1, AIR).block(1, 62, -1, AIR).block(2, 62, 0, AIR);
        rig.world.unload(new Cell(1, 61, 0));
        ready(run(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), stack)));
        for (Cell c : stack) assertEquals(COBBLE, rig.state(c.x(), c.y(), c.z()), c::toString);
    }

    @Test
    void coverIsPlacedIntoAndFlowersArePunchedOut() {
        rig.give(COBBLE, 2).block(1, 64, 0, "minecraft:short_grass");
        ready(run(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), List.of(new Cell(1, 64, 0)))));
        rig.block(1, 64, 0, "minecraft:poppy");
        ready(run(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), List.of(new Cell(1, 64, 0)))));
        assertEquals(COBBLE, rig.state(1, 64, 0));
    }

    @Test
    void refusesPlacesThatCannotBeMade() {
        StepOrder up = MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), List.of(new Cell(1, 64, 0)));
        failed("native_material_reserve", run(up));
        rig.give(COBBLE, 1).block(1, 64, 0, "minecraft:oak_slab[type=bottom,waterlogged=false]");
        failed("native_placement_not_empty", run(up));
        rig.block(1, 64, 0, "minecraft:air").block(1, 63, 0, "minecraft:air");
        failed("native_placement_anchor_changed", run(up));
    }

    @Test
    void hangsABlockOnAWallBesideTheCell() {
        rig.give(COBBLE, 1).block(1, 63, 0, "minecraft:air").block(1, 64, -1, "minecraft:stone");
        ready(run(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), List.of(new Cell(1, 64, 0)))));
    }

    @Test
    void pillarsUpOneBlock() {
        rig.give(COBBLE, 1);
        ready(run(MotorRig.step("pillar", HERE, new Spot(0, 65, 0), List.of(), List.of(HERE.cell()))));
        assertEquals(COBBLE, rig.state(0, 64, 0));
        assertEquals(65, rig.player.y(), .01);
    }

    @Test
    void pillarsUpScaffoldingToo() {
        rig.give(SCAFFOLD, 2);
        for (int y = 64; y <= 65; y++) {
            Spot from = new Spot(0, y, 0), to = new Spot(0, y + 1, 0);
            ready(run(MotorRig.step("pillar", from, to, List.of(), List.of(from.cell()), List.of(from.cell()), to, MotorRig.RULES)));
            assertEquals(SCAFFOLD, rig.state(0, y, 0).split("\\[")[0]);
        }
    }

    @Test
    void aPillarWithoutRoomIsRefused() {
        rig.give(COBBLE, 1).block(0, 66, 0, "minecraft:stone");
        failed("native_pillar_headroom_changed", run(MotorRig.step("pillar", HERE, new Spot(0, 65, 0), List.of(), List.of(HERE.cell()))));
    }

    @Test
    void digsDownAndLands() {
        rig.give("minecraft:iron_pickaxe", 1);
        ready(run(MotorRig.step("downward", HERE, new Spot(0, 63, 0), List.of(new Cell(0, 63, 0)), List.of())));
        assertEquals(63, rig.player.y(), .01);
    }

    @Test
    void aDropThatWouldKillIsNotDug() {
        rig.give("minecraft:iron_pickaxe", 1);
        for (int y = 60; y <= 62; y++) rig.block(0, y, 0, "minecraft:air");
        rig.world.fill(new com.vulpine.mcb.core.world.Box(new Cell(0, 53, 0), new Cell(0, 59, 0)), "minecraft:air");
        rig.block(0, 52, 0, "minecraft:stone");
        rig.fall = new FallDamage.Body(4, 0, FallDamage.SAFE_FALL, 1, 0, 0, false);
        failed("route_drop_hurts", run(MotorRig.step("downward", HERE, new Spot(0, 53, 0), List.of(new Cell(0, 63, 0)), List.of())));
    }

    @Test
    void cutsADescentFromTheTop() {
        rig.give("minecraft:iron_pickaxe", 1);
        for (int y = 64; y <= 66; y++) rig.block(1, y, 0, "minecraft:stone");
        ready(run(MotorRig.step("descend", HERE, new Spot(1, 63, 0),
            List.of(new Cell(1, 63, 0), new Cell(1, 64, 0), new Cell(1, 65, 0)), List.of())));
        assertEquals("minecraft:stone", rig.state(1, 66, 0));
        assertEquals("minecraft:air", rig.state(1, 63, 0));
    }

    @Test
    void aShovedBodyAndAChangedCellEndTheStep() {
        assertEquals("", rig.motors.startStep(cutEast()));
        rig.player.place(-1.5, 64, .5);
        failed("native_step_displaced", rig.run(5));
        rig.player.place(.5, 64, .5);
        rig.give(COBBLE, 1);
        rig.block(1, 64, 0, "minecraft:air");
        assertEquals("", rig.motors.startStep(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(), List.of(new Cell(1, 64, 0)))));
        rig.block(1, 64, 0, "minecraft:stone");
        failed("native_placement_changed", rig.run(5));
    }

    @Test
    void aStepThatCannotSeeItsCutGivesUp() {
        rig.block(1, 65, 0, "minecraft:oak_slab[type=bottom,waterlogged=false]").block(1, 64, 0, "minecraft:stone")
            .block(1, 66, 0, "minecraft:dirt").block(0, 66, 0, "minecraft:stone");
        rig.block(1, 65, 0, "minecraft:glass");
        failed("native_edit_occluded", run(MotorRig.step("step", HERE, new Spot(1, 65, 0), List.of(new Cell(1, 66, 0)), List.of())));
    }

    @Test
    void extendsAScaffoldingFloorFromOnTopOfIt() {
        MotorRig high = new MotorRig();
        high.world.fill(new com.vulpine.mcb.core.world.Box(new Cell(-3, 59, -3), new Cell(3, 59, 3)), "minecraft:stone");
        for (int y = 60; y <= 63; y++) high.block(0, y, 0, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
        high.give(SCAFFOLD, 1).settle();
        Cell next = new Cell(1, 63, 0);
        assertEquals("", high.motors.startStep(MotorRig.step("step", HERE, EAST, List.of(), List.of(next), List.of(next), null, MotorRig.RULES)));
        ready(high.run(200));
        assertEquals(SCAFFOLD, high.state(1, 63, 0).split("\\[")[0]);
        assertFalse(high.player.y() < 63.9, "sneaking would have dropped the body through its floor");
    }

    /** No sneaking on scaffolding, for that drops the body: two bots of the live tower ran over the rim and died (December 30). */
    @Test
    void leansOutFromAScaffoldingColumnWithoutRunningOverItsRim() {
        MotorRig high = new MotorRig();
        for (int y = 40; y <= 63; y++) high.block(0, y, 0, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]").block(1, y, -1, "minecraft:dirt");
        high.give(COBBLE, 2).settle();
        Cell next = new Cell(1, 63, 0);
        assertEquals("", high.motors.startStep(MotorRig.step("step", HERE, EAST, List.of(), List.of(next))));
        ready(high.run(200));
        assertEquals(COBBLE, high.state(1, 63, 0));
        assertEquals(64, high.player.y(), .01);
    }

    @Test
    void pillarFailsFastWhenPlacedBlockDisappearsMidJump() {
        rig.give(SCAFFOLD, 1);
        Spot to = new Spot(0, 65, 0);
        assertEquals("", rig.motors.startStep(MotorRig.step("pillar", HERE, to, List.of(), List.of(HERE.cell()), List.of(HERE.cell()), to, MotorRig.RULES)));
        for (int i = 0; i < 40 && rig.motors.status().placed().isEmpty(); i++) rig.tick();
        assertEquals(List.of(HERE.cell()), rig.motors.status().placed());
        rig.block(0, 64, 0, AIR);
        rig.tick();
        failed("native_pillar_landing_changed", rig.motors.status());
    }

    @Test
    void postEditLandingWatchdogStopsStalledBody() {
        rig.give(COBBLE, 1);
        assertEquals("", rig.motors.startStep(MotorRig.step("pillar", HERE, new Spot(0, 65, 0), List.of(), List.of(HERE.cell()))));
        for (int i = 0; i < 40 && rig.motors.status().placed().isEmpty(); i++) rig.tick();
        assertEquals(List.of(HERE.cell()), rig.motors.status().placed());
        for (int i = 0; i < 65 && rig.motors.active(); i++) {
            rig.player.place(.5, 65.25, .5);
            rig.tick();
        }
        failed("native_step_no_progress", rig.motors.status());
    }
}
