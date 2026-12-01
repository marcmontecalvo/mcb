package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.RouteReflex;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Backing off from a hostile that is too close, through the same route motor as any walk (the
 * motor knows nothing about threats). The retreat pre-empts whatever the walk was doing; when
 * it ends the walk plans again from where the body stands.
 */
final class Reflex {
    private final Env env;

    Reflex(Env env) {
        this.env = env;
    }

    /** Starts a retreat when a hostile is within range of a standing body; true when one started or the walk ended on a refusal. */
    boolean check(Walk w, Frame f) {
        if (w.phase == Walk.Phase.REFLEX) return false;
        List<Map<String, Object>> threats = new ArrayList<>();
        for (Entity e : f.entities) {
            if (RouteReflex.HOSTILES.contains(e.type())) threats.add(Map.of("type", e.type(), "position", List.of(e.x(), e.y(), e.z())));
        }
        if (threats.isEmpty()) return false;
        List<RouteMotor.Point> points = RouteReflex.retreat(motorPose(f), threats, f.geometry);
        if (points.isEmpty()) return false;
        if (w.kind != Walk.Kind.NONE) env.ports.motor().cancel("threat_reflex");
        w.idle();
        w.planner = null;
        List<Spot> route = points.stream().map(p -> new Spot((int) Math.floor(p.x()), p.y(), (int) Math.floor(p.z()))).toList();
        RouteOrder order = Orders.route(env.id("route"), route, w.rules, f.body);
        String refusal = env.ports.motor().startRoute(order);
        if (!refusal.isEmpty()) {
            w.refused(refusal);
            return true;
        }
        w.order(Walk.Kind.RETREAT, order.id());
        w.phase = Walk.Phase.REFLEX;
        env.emit("reflex_retreat", "route_id", order.id(), "points", route.size());
        return true;
    }

    /** The retreat runs in the motor; when it ends (any way), plan again. */
    void tick(Walk w) {
        MotorStatus s = env.ports.motor().status();
        if (!s.id().equals(w.orderId)) {
            w.refused("motor_lost_order");
            return;
        }
        if (s.state() == MotorStatus.State.FOLLOWING) return;
        env.emit("native_route_finished", "route_id", w.orderId, "state", s.state().name().toLowerCase(java.util.Locale.ROOT),
            "reason", s.reason());
        w.replan();
    }

    private static RouteMotor.Pose motorPose(Frame f) {
        Pose p = f.pose;
        return new RouteMotor.Pose(p.x(), p.y(), p.z(), f.body.vx(), f.body.vz(), p.yaw(), p.onGround(),
            f.body.food(), f.body.inWater());
    }
}
