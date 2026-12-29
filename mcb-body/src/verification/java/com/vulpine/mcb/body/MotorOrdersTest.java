package com.vulpine.mcb.body;

import com.vulpine.mcb.core.nav.LeapOrder;
import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.MovePolicy;
import com.vulpine.mcb.core.nav.RouteOrder;
import com.vulpine.mcb.core.nav.Spot;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.nav.StepRules;
import com.vulpine.mcb.core.world.Cell;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** The navigator's orders as the motors' own inputs, and the motors' status maps read back as MotorStatus. */
public final class MotorOrdersTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }
    private static void refused(Runnable call, String reason) {
        try { call.run(); }
        catch (IllegalArgumentException e) {
            check(e.getMessage().equals(reason), "refusal " + reason + ": " + e.getMessage());
            return;
        }
        check(false, "expected refusal " + reason);
    }

    private static final MovePolicy MOVE = new MovePolicy(true, true, true, 3, 2, true, true);
    private static final StepRules RULES = new StepRules(true, true, true, true, 64, 64, Map.of("minecraft:cobblestone", 287), 3, 160,
            List.of("minecraft:cobblestone"), Set.of("minecraft:chest"), Set.of(new Cell(9, 9, 9)));

    public static void main(String[] args) {
        routes();
        steps();
        leaps();
        statuses();
        System.out.println("MotorOrders: " + checks + " checks passed");
    }

    private static void routes() {
        var order = new RouteOrder("nav:route:1", List.of(new Spot(0, 64, 0), new Spot(1, 64.5, 0), new Spot(2, 64.5, 0)),
                MOVE, false, .2, Set.of());
        var motor = MotorOrders.route(order);
        check(motor.id().equals("nav:route:1") && motor.active(), "a route order is a running RouteMotor with its id");
        check(motor.status().get("next_index").equals(1) && motor.status().get("length").equals(3), "it heads for point 1");
        var centre = MotorOrders.route(new RouteOrder("c", List.of(new Spot(0, 64, 0), new Spot(0, 64, 0)), MOVE, true, .05, Set.of()));
        check(centre.active(), "a centring order is a centre-only route");
        refused(() -> MotorOrders.route(new RouteOrder("far", List.of(new Spot(0, 64, 0), new Spot(4, 64, 0)), MOVE, false, .2, Set.of())),
                "route_edge_permission");
        var letGo = MotorOrders.route(new RouteOrder("down", List.of(new Spot(0, 67, 0), new Spot(0, 64, 0)), MOVE, false, .2, Set.of()));
        check(letGo.active(), "a let-go off a ladder is an order the motor takes");
    }

    private static void steps() {
        var pillar = new StepOrder("nav:step:1", new Spot(3, 64.5, 4), new Spot(3, 65.5, 4), "pillar", List.of(),
                List.of(new Cell(3, 64, 4)), List.of(), new Spot(3, 65.5, 4), RULES, Map.of("minecraft:stone", "minecraft:iron_pickaxe"));
        var json = MotorOrders.step(pillar);
        check(json.getAsJsonObject("plan").getAsJsonArray("source").get(1).getAsInt() == 64, "a slab source is sent as its cell");
        check(json.getAsJsonObject("plan").getAsJsonArray("exit").get(1).getAsDouble() == 65.5, "the exit keeps its feet height");
        var policy = json.getAsJsonObject("terrain_policy");
        check(policy.get("interaction_tick_limit").getAsInt() == 160, "limits map 1:1");
        check(policy.getAsJsonObject("reserve").get("minecraft:cobblestone").getAsInt() == 287, "the reserve goes along item by item");
        check(policy.getAsJsonArray("material_allowlist").get(0).getAsString().equals("minecraft:cobblestone"), "materials are the allowlist");
        check(policy.getAsJsonArray("protected_positions").size() == 1, "protected cells");
        check(json.getAsJsonObject("tools").get("minecraft:stone").getAsString().equals("minecraft:iron_pickaxe"), "tools");
        var motor = new StepMotor(json);
        check(motor.active() && motor.status().get("step_id").equals("nav:step:1"), "StepMotor takes the order");
        var cut = new StepOrder("nav:step:2", new Spot(0, 64, 0), new Spot(1, 64, 0), "step", List.of(new Cell(1, 64, 0), new Cell(1, 65, 0)),
                List.of(), List.of(), null, RULES, Map.of());
        var cutJson = MotorOrders.step(cut);
        check(!cutJson.getAsJsonObject("plan").has("exit") && !cutJson.has("tools"), "no exit and no tools are left out");
        check(new StepMotor(cutJson).active(), "a two-cell cut is a step");
        var scaffold = new StepOrder("s", new Spot(0, 64, 0), new Spot(0, 65, 0), "pillar", List.of(), List.of(new Cell(0, 64, 0)),
                List.of(new Cell(0, 64, 0)), new Spot(0, 65, 0), RULES, Map.of());
        check(MotorOrders.step(scaffold).getAsJsonObject("plan").getAsJsonArray("scaffold").size() == 1, "scaffold cells go along");
    }

    private static void leaps() {
        check(MotorOrders.leap(new LeapOrder("nav:leap:1", Leap.GAP, new Spot(0, 64, 0), new Spot(3, 64, 0), MOVE)).active(), "a two-wide gap with sprint");
        check(MotorOrders.leap(new LeapOrder("nav:leap:2", Leap.WIND, new Spot(0, 64, 0), new Spot(1, 70, 0), MOVE)).active(), "a launch onto a ledge");
        check(MotorOrders.leap(new LeapOrder("nav:leap:3", Leap.CLUTCH, new Spot(0, 84, 0), new Spot(0, 64, -1), MOVE)).active(), "a landing on water");
        var walking = new MovePolicy(true, false, true, 3, 1, true, true);
        refused(() -> MotorOrders.leap(new LeapOrder("g", Leap.GAP, new Spot(0, 64, 0), new Spot(3, 64, 0), walking)), "leap_permission");
    }

    private static void statuses() {
        var route = MotorOrders.status(MotorStatus.Kind.ROUTE, Map.of("route_id", "r", "state", "following", "reason", "", "next_index", 3));
        check(route.kind() == MotorStatus.Kind.ROUTE && route.id().equals("r") && route.state() == MotorStatus.State.FOLLOWING
                && route.nextIndex() == 3, "a following route");
        check(MotorOrders.status(MotorStatus.Kind.ROUTE, Map.of("route_id", "r", "state", "done", "reason", "", "next_index", 3)).state()
                == MotorStatus.State.DONE, "done");
        var stopped = MotorOrders.status(MotorStatus.Kind.ROUTE, Map.of("route_id", "r", "state", "needs_replan",
                "reason", "route_no_progress", "next_index", 2));
        check(stopped.state() == MotorStatus.State.NEEDS_REPLAN && stopped.reason().equals("route_no_progress"), "needs replan with reason");
        check(stopped.detail().isEmpty() && route.detail().isEmpty(), "no detail given, none read");
        var swept = MotorOrders.status(MotorStatus.Kind.ROUTE, Map.of("route_id", "r", "state", "needs_replan",
                "reason", "route_swept_geometry_unknown_or_unsafe", "next_index", 2, "detail", "site=swim step=2"));
        check(swept.detail().equals("site=swim step=2"), "a swept stop's detail is read");
        var step = MotorOrders.status(MotorStatus.Kind.STEP, Map.of("step_id", "s", "state", "edits_ready", "reason", "",
                "broken_positions", List.of(List.of(1, 64, 0)),
                "placed_positions", List.of(Map.of("position", List.of(2, 64, 0), "item", "minecraft:cobblestone"))));
        check(step.state() == MotorStatus.State.EDITS_READY && step.broken().equals(List.of(new Cell(1, 64, 0)))
                && step.placed().equals(List.of(new Cell(2, 64, 0))), "a step's edits are cells");
        var gap = MotorOrders.status(MotorStatus.Kind.LEAP, Map.of("leap_id", "g", "state", "done", "reason", "", "phase", "flight", "detail", "committed"));
        check(gap.id().equals("g") && gap.state() == MotorStatus.State.DONE && gap.detail().equals(LeapMotor.COMMITTED), "a leap");
        check(MotorOrders.status(MotorStatus.Kind.NONE, Map.of()) == MotorStatus.IDLE, "no motor is idle");
    }
}
