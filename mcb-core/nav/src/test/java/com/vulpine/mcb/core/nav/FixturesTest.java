package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.Leap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The test equipment itself: small checks so a wrong fixture does not hide behind a passing test. */
class FixturesTest {
    private static final MovePolicy MOVE = new MovePolicy(true, false, true, 3, 1, true, true);

    private static List<?> boxes(String state) {
        return (List<?>) TestFacts.facts(state).get("collision_boxes");
    }

    @Test
    void factsForCommonBlocks() {
        assertNull(TestFacts.facts(null));
        assertEquals(List.of(), boxes("minecraft:air"));
        assertEquals("minecraft:water", TestFacts.facts("minecraft:water").get("fluid"));
        assertEquals("minecraft:flowing_water", TestFacts.facts("minecraft:water[level=3]").get("fluid"));
        assertEquals("minecraft:lava", TestFacts.facts("minecraft:lava").get("fluid"));
        assertEquals("minecraft:water", TestFacts.facts("minecraft:oak_slab[type=bottom,waterlogged=true]").get("fluid"));
        assertEquals(List.of(List.of(0., 0., 0., 1., 1., 1.)), boxes("minecraft:stone"));
        assertEquals(List.of(List.of(0., .5, 0., 1., 1., 1.)), boxes("minecraft:oak_slab[type=top]"));
        assertEquals(List.of(List.of(0., 0., 0., 1., 1., 1.)), boxes("minecraft:oak_slab[type=double]"));
        assertEquals(List.of(), boxes("minecraft:scaffolding"));
        assertEquals(List.of(), boxes("minecraft:short_grass"));
        assertEquals(1, boxes("minecraft:white_carpet").size());
        assertEquals(1, boxes("minecraft:lily_pad").size());
    }

    @Test
    void stairsHaveTheBackHalfOnTheFacingSide() {
        for (String facing : List.of("north", "south", "east", "west")) {
            assertEquals(2, boxes("minecraft:oak_stairs[facing=" + facing + ",half=bottom]").size());
        }
        assertEquals(List.of(0., 0., 0., 1., .5, 1.), boxes("minecraft:oak_stairs[facing=east,half=bottom]").get(0));
        assertEquals(List.of(.5, .5, 0., 1., 1., 1.), boxes("minecraft:oak_stairs[facing=east,half=bottom]").get(1));
        assertEquals(List.of(0., .5, 0., 1., 1., 1.), boxes("minecraft:oak_stairs[facing=east,half=top]").get(0));
    }

    @Test
    void laddersAndDoorsSitOnTheirWall() {
        for (String facing : List.of("north", "south", "east", "west")) {
            assertEquals(1, boxes("minecraft:ladder[facing=" + facing + "]").size());
            assertEquals(1, boxes("minecraft:oak_door[facing=" + facing + ",open=false]").size());
        }
        assertEquals(List.of(), boxes("minecraft:oak_door[facing=north,open=true]"));
    }

    @Test
    void readerReportsUnloadedCellsAsUnknown() {
        MemoryWorld world = new MemoryWorld().unload(new Cell(0, 0, 0));
        assertNull(TestFacts.of(world).cell(0, 0, 0));
        assertEquals("minecraft:air", TestFacts.of(world).cell(1, 0, 0).get("block"));
    }

    @Test
    void fakeBodyAndScriptedMotorKeepWhatTheyAreTold() {
        FakeBody body = new FakeBody(1, 2, 3);
        body.at(4, 5, 6).onGround(false).condition(FakeBody.with(FakeBody.UNDER, 4, 5))
            .inventory(new Inventory(Map.of("minecraft:dirt", 3), 30));
        assertEquals(4, body.pose().x());
        assertFalse(body.pose().onGround());
        assertTrue(body.condition().inWater());
        assertEquals(4, body.condition().fall().health());
        assertEquals(5, body.condition().food());
        assertEquals(3, body.inventory().count("minecraft:dirt"));

        ScriptedMotor motor = new ScriptedMotor();
        motor.refusal = "route_edge_permission";
        assertEquals("route_edge_permission", motor.startRoute(route(new Spot(0, 64, 0), new Spot(1, 64, 0))));
        assertEquals("", motor.startRoute(route(new Spot(0, 64, 0), new Spot(1, 64, 0))));
        assertEquals("", motor.startLeap(new LeapOrder("g", Leap.GAP, new Spot(0, 64, 0), new Spot(2, 64, 0), MOVE)));
        assertEquals(3, motor.orders.size());
        motor.cancel("x");
        assertEquals(List.of("x"), motor.cancels);
        assertEquals(MotorStatus.IDLE, motor.status());
    }

    private static RouteOrder route(Spot... points) {
        return new RouteOrder("r", List.of(points), MOVE, false, 0, Set.of());
    }

    private static MemoryWorld floor() {
        return new MemoryWorld().fill(new Box(new Cell(-2, 63, -2), new Cell(12, 63, 12)), "minecraft:stone");
    }

    @Test
    void walkingMotorWalksARouteAtItsSpeedAndFinishes() {
        FakeBody body = new FakeBody(0.5, 64, 0.5);
        WalkingMotor motor = new WalkingMotor(floor(), body);
        assertEquals("", motor.startRoute(route(new Spot(0, 64, 0), new Spot(1, 64, 0), new Spot(2, 64, 0))));
        int ticks = 0;
        while (motor.status().state() == MotorStatus.State.FOLLOWING && ticks < 100) {
            motor.tick();
            ticks++;
        }
        assertEquals(MotorStatus.State.DONE, motor.status().state());
        assertEquals(2.5, body.pose().x(), 1e-9);
        assertTrue(ticks >= 9 && ticks <= 11, "ticks " + ticks);
    }

    @Test
    void walkingMotorReplansWhenTheNextPointStopsBeingStandable() {
        MemoryWorld world = floor();
        WalkingMotor motor = new WalkingMotor(world, new FakeBody(0.5, 64, 0.5));
        motor.startRoute(route(new Spot(0, 64, 0), new Spot(1, 64, 0)));
        world.set(new Cell(1, 63, 0), "minecraft:air");
        motor.tick();
        assertEquals(MotorStatus.State.NEEDS_REPLAN, motor.status().state());
        assertEquals("route_target_unknown_or_changed", motor.status().reason());
    }

    @Test
    void walkingMotorCentresAndCanBeScriptedToFail() {
        FakeBody body = new FakeBody(0.7, 64, 0.4);
        WalkingMotor motor = new WalkingMotor(floor(), body);
        motor.startRoute(new RouteOrder("c", List.of(new Spot(0, 64, 0), new Spot(0, 64, 0)), MOVE, true, 0.1, Set.of()));
        motor.tick();
        assertEquals(MotorStatus.State.DONE, motor.status().state());
        assertEquals(0.5, body.pose().x(), 1e-9);

        motor.failNextRouteAt(2, "route_no_progress");
        motor.startRoute(route(new Spot(0, 64, 0), new Spot(1, 64, 0), new Spot(2, 64, 0), new Spot(3, 64, 0)));
        for (int i = 0; i < 20 && motor.status().state() == MotorStatus.State.FOLLOWING; i++) motor.tick();
        assertEquals("route_no_progress", motor.status().reason());
        assertEquals(2, motor.status().nextIndex());
    }

    @Test
    void walkingMotorEditsInTwoTicksAndPillarsMoveTheBody() {
        MemoryWorld world = floor();
        world.set(new Cell(1, 64, 0), "minecraft:stone");
        FakeBody body = new FakeBody(0.5, 64, 0.5);
        WalkingMotor motor = new WalkingMotor(world, body);
        StepRules rules = new StepRules(true, true, true, true, 8, 8, Map.of(), 3, 100, List.of("minecraft:dirt"), Set.of(), Set.of());
        Cell broken = new Cell(1, 64, 0), placed = new Cell(0, 64, 0), scaffold = new Cell(0, 65, 0);
        motor.startStep(new StepOrder("s", new Spot(0, 64, 0), new Spot(1, 64, 0), "step", List.of(broken),
            List.of(placed, scaffold), List.of(scaffold), null, rules, Map.of()));
        motor.tick();
        assertEquals(MotorStatus.State.FOLLOWING, motor.status().state());
        assertEquals("minecraft:air", world.state(broken));
        assertEquals("minecraft:dirt", world.state(placed));
        assertEquals("minecraft:scaffolding", world.state(scaffold));
        motor.tick();
        assertEquals(MotorStatus.State.EDITS_READY, motor.status().state());
        assertEquals(List.of(placed, scaffold), motor.status().placed());
        assertEquals(List.of(broken), motor.status().broken());
        assertEquals(0.5, body.pose().x(), 1e-9);

        StepRules bare = new StepRules(true, true, true, true, 8, 8, Map.of(), 3, 100, List.of(), Set.of(), Set.of());
        motor.startStep(new StepOrder("p", new Spot(0, 64, 0), new Spot(0, 65, 0), "pillar", List.of(),
            List.of(new Cell(0, 64, 0)), List.of(), new Spot(0, 65, 0), bare, Map.of()));
        motor.tick();
        motor.tick();
        assertEquals(65, body.pose().y(), 1e-9);
        assertEquals("minecraft:cobblestone", world.state(new Cell(0, 64, 0)));
    }

    @Test
    void walkingMotorFliesAGapInSixTicksAndCancelReportsTheReason() {
        FakeBody body = new FakeBody(0.5, 64, 0.5);
        WalkingMotor motor = new WalkingMotor(floor(), body);
        motor.startLeap(new LeapOrder("g", Leap.GAP, new Spot(0, 64, 0), new Spot(3, 64, 0), MOVE));
        for (int i = 0; i < WalkingMotor.GAP_TICKS - 1; i++) motor.tick();
        assertEquals(MotorStatus.State.FOLLOWING, motor.status().state());
        motor.tick();
        assertEquals(MotorStatus.State.DONE, motor.status().state());
        assertEquals(3.5, body.pose().x(), 1e-9);

        motor.startLeap(new LeapOrder("g2", Leap.GAP, new Spot(3, 64, 0), new Spot(5, 64, 0), MOVE));
        motor.cancel("cancelled");
        assertEquals(MotorStatus.State.NEEDS_REPLAN, motor.status().state());
        assertEquals("cancelled", motor.status().reason());
        motor.tick();
        assertEquals(3.5, body.pose().x(), 1e-9);
    }

    @Test
    void walkingMotorClimbsToLadderPoints() {
        MemoryWorld world = floor();
        world.set(new Cell(0, 64, 0), "minecraft:ladder[facing=east]").set(new Cell(0, 65, 0), "minecraft:ladder[facing=east]");
        FakeBody body = new FakeBody(0.5, 64, 0.5);
        WalkingMotor motor = new WalkingMotor(world, body);
        motor.startRoute(route(new Spot(0, 64, 0), new Spot(0, 65, 0)));
        motor.tick();
        assertEquals(MotorStatus.State.DONE, motor.status().state());
        assertEquals(65, body.pose().y(), 1e-9);
    }
}
