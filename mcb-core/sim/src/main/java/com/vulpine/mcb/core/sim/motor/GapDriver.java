package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.nav.GapOrder;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;

/**
 * A level one or two block gap jump: centre on the runway block, run up, jump, land. It runs the mod's
 * GapMotor rules (that class is Minecraft-typed and cannot be loaded here); refusals and failures carry its codes.
 */
final class GapDriver {
    private enum Phase { POSITIONING, RUNUP, FLIGHT }

    private static final int DEADLINE = 120, LAUNCH = 12, LOW_FOOD = 6;

    private final MotorBody body;
    private final Cell source;
    private final int width, dx, dz;
    private Phase phase = Phase.POSITIONING;
    private int ticks, launchTick;
    private boolean airSeen, done;
    private String failure = "";

    GapDriver(GapOrder order, MotorBody body) {
        this.body = body;
        source = order.source().cell();
        Cell target = order.target().cell();
        int span = Math.abs(source.x() - target.x()) + Math.abs(source.z() - target.z());
        width = span - 1;
        dx = (target.x() - source.x()) / span;
        dz = (target.z() - source.z()) / span;
        if (order.policy().maxGap() < width || (width == 2 && !order.policy().sprint())) throw new IllegalArgumentException("gap_permission");
    }

    boolean active() { return !done && failure.isEmpty(); }

    boolean done() { return done; }

    String failure() { return failure; }

    void stop(String why) { failure = why; }

    Controls tick(RouteGeometry.Reader reader) {
        PlayerPhysics p = body.physics();
        String why = refusal(p, reader);
        if (!why.isEmpty()) return fail(why);
        if (phase == Phase.POSITIONING) {
            if (!p.onGround() || Math.abs(p.y() - source.y()) > .1) return fail("native_gap_runway_ground");
            double x = source.x() + .5 - dx - p.x(), z = source.z() + .5 - dz - p.z(), distance = Math.hypot(x, z);
            if (distance > .08) {
                double turn = Aim.turnTo(p, x, z);
                return input(Math.abs(turn) < 8 ? Math.min(.3, Math.max(.08, distance / 2)) : 0, turn, false, false);
            }
            if (Math.hypot(p.vx(), p.vz()) > .03) return Controls.STOP;
            phase = Phase.RUNUP;
        }
        return phase == Phase.RUNUP ? runUp(p) : flight(p);
    }

    private String refusal(PlayerPhysics p, RouteGeometry.Reader reader) {
        if (++ticks > DEADLINE) return "native_gap_deadline";
        if (!geometry(reader)) return "native_gap_geometry_changed_or_unknown";
        if (width == 2 && body.condition().food() <= LOW_FOOD) return "native_gap_food";
        double cross = (p.x() - source.x() - .5) * dz - (p.z() - source.z() - .5) * dx;
        double along = progress(p);
        if (Math.abs(cross) > .22 || p.y() < source.y() - .1 || p.y() > source.y() + 1.4 || along < -1.5 || along > width + 2.5) {
            return "native_gap_displaced_or_fell";
        }
        return new RouteGeometry(reader).clear(p.x(), p.z(), p.y(), p.y() + PlayerPhysics.HEIGHT) ? "" : "native_gap_body_clearance";
    }

    private Controls runUp(PlayerPhysics p) {
        double turn = Aim.turnTo(p, dx, dz);
        if (Math.abs(turn) > 4) return input(0, turn, false, false);
        if (!p.onGround()) return fail("native_gap_left_runway_before_jump");
        if (progress(p) > .72) return fail("native_gap_takeoff_window");
        boolean jump = progress(p) >= .05 && p.vx() * dx + p.vz() * dz > .1;
        if (jump) {
            phase = Phase.FLIGHT;
            launchTick = ticks;
        }
        return input(1, turn, jump, width == 2);
    }

    private Controls flight(PlayerPhysics p) {
        if (!p.onGround()) {
            airSeen = true;
        } else if (airSeen && progress(p) >= width + .55 && Math.abs(p.y() - source.y()) < .1) {
            done = true;
            return Controls.STOP;
        } else if (!airSeen && ticks - launchTick > LAUNCH) {
            return fail("native_gap_did_not_launch");
        }
        return input(progress(p) > width + 1 ? 0 : 1, Aim.turnTo(p, dx, dz), false, width == 2);
    }

    private double progress(PlayerPhysics p) {
        return (p.x() - source.x() - .5) * dx + (p.z() - source.z() - .5) * dz;
    }

    /** Runway and landing are whole floors, the gap between is open two deep, and the way is clear overhead. */
    private boolean geometry(RouteGeometry.Reader reader) {
        var geometry = new RouteGeometry(reader);
        int y = source.y(), span = width + 1;
        for (int at = -1; at < span + 3; at++) {
            int x = source.x() + dx * at, z = source.z() + dz * at;
            if (!geometry.clear(x + .5, z + .5, y, y + 3.2)) return false;
            if (at > 0 && at < span) {
                for (int deep = 1; deep <= 2; deep++) if (!CellFacts.empty(reader.cell(x, y - deep, z))) return false;
            } else if (!CellFacts.cube(reader.cell(x, y - 1, z)) || !geometry.standable(new RouteMotor.Point(x, y, z))) {
                return false;
            }
        }
        return true;
    }

    private Controls fail(String why) {
        stop(why);
        return Controls.STOP;
    }

    private static Controls input(double forward, double turn, boolean jump, boolean sprint) {
        return new Controls(forward, Aim.clamp(turn), jump, sprint, false);
    }
}
