package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.TideMotor;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;

/**
 * The stretches of a walk's route over open water that a body with a Riptide trident is thrown along. The route is the one
 * it would swim; the motor hands the body back in the water, where the route goes on or a new one is planned.
 */
final class Riding {
    /** The body goes at least this far from where a ride ended before the next: it does not begin the one it just gave up. */
    private static final double AGAIN = 6;
    /** A ride that came less far than this got nowhere. */
    private static final int NOWHERE = 3;
    /** Cells under the surface that a route may run and still be ridden over. */
    private static final int LIFT = 2;

    private final Env env;

    Riding(Env env) {
        this.env = env;
    }

    /** Sets out from this node of the route, which the body has come to; false when this is not water to ride. */
    boolean begin(Walk w, Frame f, int index) {
        int level = f.abilities().riptide();
        if (level == 0 || !f.body.inWater() || w.rideEnded != null && f.pose.distanceTo(w.rideEnded) < AGAIN) return false;
        List<RouteMotor.Point> way = stretch(w, f, index);
        if (way.size() < 2 || !TideMotor.opens(f.geometry, way, 0, level)) return false;
        var points = way.stream().map(p -> new Spot((int) p.x(), p.y(), (int) p.z())).toList();
        TideOrder order = new TideOrder(env.id("tide"), points, level);
        String refusal = env.ports.motor().startTide(order);
        w.rideEnded = f.pose.cell();
        if (!refusal.isEmpty()) {
            env.emit("order_refused", "reason", refusal, "from", points.getFirst().toString(), "to", points.getLast().toString());
            return false;
        }
        w.order(Walk.Kind.TIDE, order.id());
        w.index = w.from = index;
        w.to = index + points.size() - 1;
        env.emit("ride_started", "tide_id", order.id(), "level", level, "blocks", points.size() - 1);
        return true;
    }

    /** The route's surface water from this node on, up to the first edit, step or bank. */
    private List<RouteMotor.Point> stretch(Walk w, Frame f, int index) {
        List<RouteMotor.Point> way = new ArrayList<>();
        var nodes = w.feed.nodes();
        for (int i = index; i < nodes.size(); i++) {
            var p = new RouteMotor.Point(nodes.get(i).x(), nodes.get(i).y(), nodes.get(i).z());
            // A swimmer's route may run through the top cells of the water as well as over it.
            for (int up = 1; up <= LIFT; up++) {
                var over = new RouteMotor.Point(p.x(), nodes.get(i).y() + up, p.z());
                if (f.geometry.swimSurface(over)) p = over;
            }
            if (!way.isEmpty() && p.y() != way.getFirst().y() || !f.geometry.swimSurface(p)) break;
            way.add(p);
        }
        return way;
    }

    /** Reads the motor back; true when the walk goes on along its route from {@link Walk#index}. */
    boolean tick(Walk w, Frame f, MotorStatus s) {
        if (s.nextIndex() > w.lastNext) {
            w.lastNext = s.nextIndex();
            w.advanced(f.tick);
        }
        if (s.state() == MotorStatus.State.FOLLOWING) return false;
        Cell feet = f.pose.cell();
        env.emit("ride_finished", "tide_id", s.id(), "state", s.state().name().toLowerCase(java.util.Locale.ROOT), "reason", s.reason(),
            "blocks", s.nextIndex());
        // Where it only ran out of room the next stretch is begun as soon as there is one.
        boolean stopped = s.state() != MotorStatus.State.DONE || !s.detail().isEmpty() || s.nextIndex() < NOWHERE;
        w.rideEnded = stopped ? feet : null;
        if (s.nextIndex() > 0) {
            w.passed();
            w.clock.gained(f.tick);
        }
        int here = w.feed.beside(w.from + s.nextIndex(), feet);
        // The end of a partial route is no bank: planned on from here, the water may go on for another ride.
        if (here < 0 || !stopped && !w.feed.complete()) {
            w.replan();
            return false;
        }
        w.index = here;
        w.idle();
        return true;
    }
}
