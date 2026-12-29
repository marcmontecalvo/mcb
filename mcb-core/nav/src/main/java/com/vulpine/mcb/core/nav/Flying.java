package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.FlightPlanner;
import com.vulpine.mcb.body.GlideMotor;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.world.Cell;

/**
 * The part of a long walk that is flown: where the body could start walking, it is asked whether the way is shorter by
 * elytra, and the flight motor takes it there. What is left from the landing is walked. A flight that has left the ground
 * always lands before the walk does anything else.
 */
final class Flying {
    /** Flights in one walk that brought the body nowhere before it walks the rest. */
    static final int FAILURES = 2;
    /** A flight that ended this much nearer the goal was worth it, however it ended. */
    private static final double GAIN = 64;
    /** The walk was sent to a place this far from the one flown to: the flight comes down and sets out anew. */
    private static final double MOVED = 48;

    private final Env env;

    Flying(Env env) {
        this.env = env;
    }

    /** Sets out by air when that is the better way; false when the body walks. */
    boolean begin(Walk w, Frame f) {
        if (w.flightsFailed >= FAILURES || !f.pose.onGround() || w.stance().isEmpty()) return false;
        Cell to = w.destination().centre();
        var choice = FlightPlanner.choose(f.pose.x(), f.pose.y(), f.pose.z(), new RouteMotor.Point(to.x(), to.y(), to.z()),
            f.wings(), env.ports.terrain()::top);
        if (!choice.fly()) {
            // What a body with wings on its back walks for is worth a word, once for each reason.
            if (f.wings().uses() > 0 && !choice.why().equals("near") && !choice.why().equals(w.grounded)) {
                w.grounded = choice.why();
                env.emit("flight_not_taken", "reason", choice.why(), "goal", to.text());
            }
            return false;
        }
        FlightOrder order = new FlightOrder(env.id("flight"), new Spot(to.x(), to.y(), to.z()), f.wings().rockets());
        String refusal = env.ports.motor().startFlight(order);
        if (!refusal.isEmpty()) {
            w.flightsFailed = FAILURES;
            env.emit("order_refused", "reason", refusal, "from", f.pose.cell().text(), "to", to.text());
            return false;
        }
        w.dropPrefetch("flying");
        w.flownFrom = f.pose.distanceTo(to);
        w.flownTo = to;
        w.phase = Walk.Phase.FLY; // looked at from the next tick on, as the motor moves then
        w.order(Walk.Kind.FLIGHT, order.id());
        env.emit("flight_started", "flight_id", order.id(), "goal", to.text(), "distance", w.flownFrom, "rockets", choice.rockets(),
            "ticks", choice.ticks());
        return true;
    }

    /** Whether the flight is past breaking off: it lands first. */
    boolean committed(Walk w) {
        return w.kind == Walk.Kind.FLIGHT && GlideMotor.COMMITTED.equals(env.ports.motor().status().detail());
    }

    void tick(Walk w, Frame f) {
        MotorStatus s = env.ports.motor().status();
        if (!s.id().equals(w.orderId)) {
            w.refused("motor_lost_order");
            return;
        }
        if (s.state() == MotorStatus.State.FOLLOWING) {
            if (w.next != null && w.next.centre().distanceSquared(w.flownTo) > MOVED * MOVED) env.ports.motor().cancel("redirected");
            return;
        }
        if (GlideMotor.COMMITTED.equals(s.detail())) return;
        double left = f.pose.distanceTo(w.flownTo);
        boolean done = s.state() == MotorStatus.State.DONE;
        env.emit("flight_finished", "flight_id", s.id(), "state", s.state().name().toLowerCase(java.util.Locale.ROOT), "reason", s.reason(),
            "left", left);
        if (done || left < w.flownFrom - GAIN) {
            w.passed();
            w.advanced(f.tick);
            w.clock.gained(f.tick);
        } else if (!s.reason().equals("redirected")) {
            w.flightsFailed++;
            w.motorReason = s.reason();
        }
        if (w.next != null) w.turn(f.tick);
        else w.replan();
    }
}
