package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.nav.FlightOrder;
import com.vulpine.mcb.core.nav.LeapOrder;
import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.RouteOrder;
import com.vulpine.mcb.core.nav.Spot;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.nav.TideOrder;
import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The navigator's orders in the motors' own input (the JSON the motors' constructors parse, so every order goes
 * through one validation), and the motors' status maps read back as
 * {@link MotorStatus}. Pure translation: what to order is nav's decision.
 */
final class MotorOrders {
    private MotorOrders() {}

    /** Throws the constructor's IllegalArgumentException (its message is the refusal code). */
    static RouteMotor route(RouteOrder order) {
        var points = new ArrayList<RouteMotor.Point>();
        for (Spot s : order.points()) points.add(new RouteMotor.Point(s.x(), s.y(), s.z()));
        var m = order.policy();
        return new RouteMotor(order.id(), points, new RouteMotor.Policy(m.diagonals(), m.sprint(), m.shapes(), m.maxDrop(),
                m.swim(), m.climb()), order.centerOnly(), order.arrivalRadius());
    }

    static JsonObject step(StepOrder order) {
        var plan = new JsonObject();
        // StepMotor takes whole cells for source and target; the exit keeps its feet height (a slab top).
        plan.add("source", cell(order.source().cell()));
        plan.add("target", cell(order.target().cell()));
        plan.addProperty("kind", order.kind());
        plan.add("breaks", cells(order.breaks()));
        plan.add("places", cells(order.places()));
        if (!order.scaffold().isEmpty()) plan.add("scaffold", cells(order.scaffold()));
        if (order.exit() != null) {
            var exit = new JsonArray();
            exit.add(order.exit().x());
            exit.add(order.exit().y());
            exit.add(order.exit().z());
            plan.add("exit", exit);
        }
        var r = order.rules();
        var policy = new JsonObject();
        policy.addProperty("allow_break", r.allowBreak());
        policy.addProperty("allow_place", r.allowPlace());
        policy.addProperty("allow_bridge", r.allowBridge());
        policy.addProperty("allow_pillar", r.allowPillar());
        policy.addProperty("break_budget", r.breakBudget());
        policy.addProperty("place_budget", r.placeBudget());
        var reserve = new JsonObject();
        new TreeMap<>(r.reserve()).forEach(reserve::addProperty);
        policy.add("reserve", reserve);
        policy.addProperty("max_support_stack", r.maxSupportStack());
        policy.addProperty("interaction_tick_limit", r.tickLimit());
        policy.add("material_allowlist", strings(r.materials()));
        policy.add("protected_blocks", strings(new java.util.TreeSet<>(r.protectedBlocks())));
        policy.add("protected_positions", cells(new java.util.TreeSet<>(r.protectedCells())));
        var out = new JsonObject();
        out.addProperty("step_id", order.id());
        out.add("plan", plan);
        out.add("terrain_policy", policy);
        if (!order.tools().isEmpty()) {
            var tools = new JsonObject();
            new TreeMap<>(order.tools()).forEach(tools::addProperty);
            out.add("tools", tools);
        }
        return out;
    }

    /** Throws the constructor's IllegalArgumentException, as {@link #route}. */
    static LeapMotor leap(LeapOrder order) {
        return new LeapMotor(order.id(), order.kind(), point(order.source()), point(order.target()), order.policy().sprint(),
                order.policy().maxGap());
    }

    static GlideMotor flight(FlightOrder order) {
        return new GlideMotor(order.id(), point(order.target()), order.rockets());
    }

    /** Throws the constructor's IllegalArgumentException, as {@link #route}. */
    static TideMotor tide(TideOrder order) {
        return new TideMotor(order.id(), order.points().stream().map(MotorOrders::point).toList(), order.level());
    }

    private static RouteMotor.Point point(Spot s) { return new RouteMotor.Point(s.x(), s.y(), s.z()); }

    /** A motor slot's status map; {@code kind} NONE (nothing in the slot nav ordered) is IDLE. */
    static MotorStatus status(MotorStatus.Kind kind, Map<String, Object> status) {
        if (kind == MotorStatus.Kind.NONE) return MotorStatus.IDLE;
        String id = String.valueOf(status.get(switch (kind) {
            case ROUTE -> "route_id";
            case STEP -> "step_id";
            case LEAP -> "leap_id";
            case FLIGHT -> "flight_id";
            case TIDE -> "tide_id";
            case NONE -> throw new IllegalStateException();
        }));
        var state = switch (String.valueOf(status.get("state"))) {
            case "following" -> MotorStatus.State.FOLLOWING;
            case "done" -> MotorStatus.State.DONE;
            case "edits_ready" -> MotorStatus.State.EDITS_READY;
            default -> MotorStatus.State.NEEDS_REPLAN;
        };
        String reason = String.valueOf(status.getOrDefault("reason", ""));
        int next = status.get("next_index") instanceof Number n ? n.intValue() : 0;
        var broken = new ArrayList<Cell>();
        if (status.get("broken_positions") instanceof List<?> list) for (Object p : list) broken.add(cell(p));
        var placed = new ArrayList<Cell>();
        if (status.get("placed_positions") instanceof List<?> list)
            for (Object p : list) if (p instanceof Map<?, ?> m) placed.add(cell(m.get("position")));
        String detail = String.valueOf(status.getOrDefault("detail", ""));
        return new MotorStatus(kind, id, state, reason, next, placed, broken, detail);
    }

    private static Cell cell(Object raw) {
        var xyz = (List<?>) raw;
        return new Cell(((Number) xyz.get(0)).intValue(), ((Number) xyz.get(1)).intValue(), ((Number) xyz.get(2)).intValue());
    }

    private static JsonArray cell(Cell c) {
        var a = new JsonArray();
        a.add(c.x());
        a.add(c.y());
        a.add(c.z());
        return a;
    }

    private static JsonArray cells(Collection<Cell> cells) {
        var a = new JsonArray();
        for (Cell c : cells) a.add(cell(c));
        return a;
    }

    private static JsonArray strings(Collection<String> values) {
        var a = new JsonArray();
        values.forEach(a::add);
        return a;
    }
}
