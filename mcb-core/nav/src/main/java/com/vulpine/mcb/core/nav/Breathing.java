package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;

/**
 * The surface-and-refill phase before a deep dive or during a low-air abort. A plan or step whose
 * dive needs more air than the body holds now (yet fits inside {@code maxAir}) waits in a breathable
 * cell until oxygen refills, then plans again. If already underwater with low air, swims along the
 * shortest escape path to air first.
 */
final class Breathing {
    static final String TOO_DEEP = "too_deep_to_dive";
    static final String NO_AIR = "no_air";
    private static final long REPORT_EVERY = 40;
    private static final int MAX_SURFACE_TICKS = 400;

    private final Env env;

    Breathing(Env env) {
        this.env = env;
    }

    /** Refills to full air before diving, or fails fast when {@code shortfall} cannot fit inside maxAir. */
    void begin(Walk w, Frame f, int shortfall) {
        var breath = f.body.breath();
        int plannedAir = w.input != null ? w.input.body().breath().air() : breath.air();
        if (plannedAir + shortfall > breath.maxAir()) {
            w.motorReason = TOO_DEEP;
            w.fail(GoToAction.UNREACHABLE);
            return;
        }
        // Live breathing during a sliced search can refill air before planning finishes; skip the wait if already ready.
        if (!f.body.eyeInWater() && (breath.breathesUnderwater() || breath.air() >= breath.maxAir())) {
            w.replan();
            return;
        }
        start(w, f, breath.maxAir());
    }

    /** Aborted mid-dive with low air: swim to air and refill before replanning. */
    void surface(Walk w, Frame f) {
        start(w, f, f.body.breath().maxAir());
    }

    private static void start(Walk w, Frame f, int targetAir) {
        w.airNeeded = targetAir;
        w.breatheEmitAt = f.tick;
        w.breatheSubmergedTicks = 0;
        w.go(Walk.Phase.BREATHE);
    }

    void tick(Walk w, Frame f) {
        var breath = f.body.breath();
        if (!f.body.eyeInWater()) {
            if (w.kind == Walk.Kind.ROUTE) {
                env.ports.motor().cancel("surfaced");
                w.idle();
            }
            w.breatheSubmergedTicks = 0;
            if (breath.breathesUnderwater() || breath.air() >= w.airNeeded) {
                w.replan();
                return;
            }
            emit(w, f, false);
            return;
        }
        if (++w.breatheSubmergedTicks > MAX_SURFACE_TICKS) {
            if (w.kind != Walk.Kind.NONE) w.halt(env.ports.motor(), NO_AIR);
            w.idle();
            w.motorReason = NO_AIR;
            w.fail(GoToAction.UNREACHABLE);
            return;
        }
        if (w.kind == Walk.Kind.ROUTE) {
            MotorStatus s = env.ports.motor().status();
            if (s.id().equals(w.orderId) && s.state() == MotorStatus.State.FOLLOWING) {
                emit(w, f, true);
                return;
            }
            w.idle();
        }
        Cell feet = Arrival.feet(f.pose);
        List<RouteMotor.Point> path = f.geometry.surfacePath(f.pose.x(), feet.y(), f.pose.z());
        if (path.size() >= 2) {
            List<Spot> spots = new ArrayList<>(path.size());
            for (var p : path) spots.add(new Spot((int) Math.floor(p.x()), p.y(), (int) Math.floor(p.z())));
            RouteOrder order = Orders.route(env.id("route"), spots, w.rules, f.body);
            String refusal = env.ports.motor().startRoute(order);
            if (refusal.isEmpty()) {
                w.order(Walk.Kind.ROUTE, order.id());
                emit(w, f, true);
                return;
            }
        } else if (!breath.breathesUnderwater() && !Double.isFinite(f.geometry.airEscapeTicks(feet.x(), feet.y(), feet.z()))) {
            w.motorReason = NO_AIR;
            w.fail(GoToAction.UNREACHABLE);
            return;
        }
        emit(w, f, true);
    }

    private void emit(Walk w, Frame f, boolean surfacing) {
        if (f.tick >= w.breatheEmitAt) {
            env.emit("walk_breathing", "air", f.body.breath().air(), "needed", w.airNeeded, "surfacing", surfacing);
            w.breatheEmitAt = f.tick + REPORT_EVERY;
        }
    }
}
