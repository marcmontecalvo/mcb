package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.LeapMotor;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.nav.LeapOrder;
import com.vulpine.mcb.core.nav.MotorPort;
import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.NavFacts;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.nav.RouteOrder;
import com.vulpine.mcb.core.nav.Spot;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * nav's {@link MotorPort} over a simulated player: the real {@link RouteMotor} for walking, and the real {@link LeapMotor},
 * and a driver with the mod's StepMotor rules for terrain edits. One order runs at a time. Ticked
 * after the navigator and before the player's physics, as in the mod.
 */
public final class SimMotors implements MotorPort {
    private final MotorBody body;
    private final NavTerrain terrain;
    private final Supplier<Set<Cell>> keepShut;
    private final Doors doors;
    private MotorStatus.Kind kind = MotorStatus.Kind.NONE;
    private String id = "";
    private RouteMotor route;
    /** The cells of the running route. */
    private List<Cell> cells = List.of();
    private StepDriver step;
    private LeapMotor leap;
    private double leapTilt;
    private Set<Cell> shut = Set.of();

    /** keepShut: the running walk's doors to leave shut, read when an order starts. */
    public SimMotors(MotorBody body, NavTerrain terrain, Supplier<Set<Cell>> keepShut) {
        this.body = body;
        this.terrain = terrain;
        this.keepShut = keepShut;
        this.doors = new Doors(body, terrain);
    }

    @Override
    public String startRoute(RouteOrder order) {
        try {
            var points = new ArrayList<RouteMotor.Point>();
            for (Spot s : order.points()) points.add(new RouteMotor.Point(s.x(), s.y(), s.z()));
            var m = order.policy();
            var motor = new RouteMotor(order.id(), points, new RouteMotor.Policy(m.diagonals(), m.sprint(), m.shapes(), m.maxDrop(),
                m.swim(), m.climb()), order.centerOnly(), order.arrivalRadius());
            begin(MotorStatus.Kind.ROUTE, order.id());
            route = motor;
            cells = order.points().stream().map(s -> new Cell(s.x(), (int) Math.floor(s.y()), s.z())).toList();
        } catch (IllegalArgumentException refused) {
            return refused.getMessage();
        }
        return "";
    }

    @Override
    public String startStep(StepOrder order) {
        try {
            var driver = new StepDriver(order, body, terrain);
            begin(MotorStatus.Kind.STEP, order.id());
            step = driver;
        } catch (IllegalArgumentException refused) {
            return refused.getMessage();
        }
        return "";
    }

    @Override
    public String startLeap(LeapOrder order) {
        try {
            var driver = new LeapMotor(order.id(), order.kind(), point(order.source()), point(order.target()), order.policy().sprint(),
                order.policy().maxGap());
            begin(MotorStatus.Kind.LEAP, order.id());
            leap = driver;
        } catch (IllegalArgumentException refused) {
            return refused.getMessage();
        }
        return "";
    }

    /** The new order replaces the running one. */
    private void begin(MotorStatus.Kind started, String orderId) {
        route = null;
        step = null;
        if (leap != null && !leap.committed()) leap = null;
        kind = started;
        id = orderId;
        shut = keepShut.get();
    }

    @Override
    public String strike(String uuid) {
        return body.strike(uuid);
    }

    @Override
    public void cancel(String reason) {
        if (route != null) {
            if (route.active()) route.stop(reason);
            route.release();
        }
        if (step != null && step.active()) step.stop(reason);
        if (leap != null && leap.driving()) leap.stop(reason);
    }

    @Override
    public MotorStatus status() {
        return switch (kind) {
            case NONE -> MotorStatus.IDLE;
            case ROUTE -> {
                var raw = route.status();
                yield new MotorStatus(kind, id, state(String.valueOf(raw.get("state"))), String.valueOf(raw.get("reason")),
                    (Integer) raw.get("next_index"), List.of(), List.of(), String.valueOf(raw.getOrDefault("detail", "")));
            }
            case STEP -> new MotorStatus(kind, id, step.active() ? MotorStatus.State.FOLLOWING : step.ready() ? MotorStatus.State.EDITS_READY
                : MotorStatus.State.NEEDS_REPLAN, step.failure(), 0, step.placed(), step.broken());
            case LEAP -> {
                var raw = leap.status();
                yield new MotorStatus(kind, id, state(String.valueOf(raw.get("state"))), String.valueOf(raw.get("reason")), 0, List.of(), List.of(),
                    String.valueOf(raw.get("detail")));
            }
        };
    }

    private static MotorStatus.State state(String routeState) {
        return switch (routeState) {
            case "following" -> MotorStatus.State.FOLLOWING;
            case "done" -> MotorStatus.State.DONE;
            default -> MotorStatus.State.NEEDS_REPLAN;
        };
    }

    /** An order is under way, or a leap too far gone to break off is coming down. */
    public boolean active() {
        return (route != null && route.active()) || (step != null && step.active()) || (leap != null && leap.driving());
    }

    /** What the body holds this tick; handsBusy: it is mining or using something and must not be pulled off it. */
    public Controls tick(boolean handsBusy) {
        doors.closeBehind();
        if (!active()) return treadWater(handsBusy);
        doors.openNear(shut);
        if (route != null) doors.switchNear(cells.subList(Math.min((Integer) route.status().get("next_index"), cells.size()), cells.size()), shut);
        // Powder snow is a floor under leather boots, as the plan saw it.
        RouteGeometry.Reader facts = com.vulpine.mcb.body.PowderSnowFloor.of(NavFacts.reader(terrain, shut), body.condition().frost().leatherBoots(), body.condition().frost().inPowderSnow());
        if (leap != null && leap.driving()) return leap(facts);
        if (step != null) return step.tick(facts);
        RouteMotor.Input in = route.tick(pose(), new RouteGeometry(facts), body.condition().fall());
        return route.active() ? new Controls(in.forward(), in.yaw(), in.jump(), in.sprint(), in.sneak()) : Controls.STOP;
    }

    /** Degrees the view tilts this tick: a step aims at its work, everything else levels it. */
    public double tilt() {
        return step != null && step.active() ? step.tilt() : leap != null && leap.driving() ? leapTilt : RouteMotor.levelPitch(body.pitch());
    }

    /** With nothing running, a body whose head is under water (or left afloat by its route) swims up. */
    private Controls treadWater(boolean handsBusy) {
        if (!body.physics().inWater()) return Controls.STOP;
        var c = body.condition();
        var geometry = new RouteGeometry(NavFacts.reader(terrain, Set.of()));
        RouteMotor.Pose pose = pose();
        if (handsBusy) {
            double escape = c.eyeInWater()
                ? geometry.airEscapeTicks((int) Math.floor(pose.x()), (int) Math.floor(pose.y()), (int) Math.floor(pose.z()))
                : 0.0;
            if (!RouteMotor.drowning(c.eyeInWater(), c.breath(), escape)) return Controls.STOP;
        }
        if (!RouteMotor.afloat(route, pose, c.eyeInWater(), geometry)) return Controls.STOP;
        if (!c.eyeInWater()) return Controls.STOP.withJump(true);
        RouteMotor.Surface way = RouteMotor.surface(pose, pose.y() + PlayerPhysics.EYE, geometry);
        return new Controls(way.forward(), way.yaw(), way.jump(), false, way.sneak());
    }

    private Controls leap(RouteGeometry.Reader facts) {
        PlayerPhysics p = body.physics();
        var c = body.condition();
        LeapMotor.Input in = leap.tick(new LeapMotor.Body(p.x(), p.y(), p.z(), p.vx(), p.vy(), p.vz(), p.yaw(), body.pitch(), p.onGround(),
            p.inWater(), c.food(), c.fall()), facts, body);
        leapTilt = in.tilt();
        return leap.driving() ? new Controls(in.forward(), in.turn(), in.jump(), in.sprint(), false) : Controls.STOP;
    }

    private static RouteMotor.Point point(Spot s) { return new RouteMotor.Point(s.x(), s.y(), s.z()); }

    private RouteMotor.Pose pose() {
        PlayerPhysics p = body.physics();
        return new RouteMotor.Pose(p.x(), p.y(), p.z(), p.vx(), p.vz(), p.yaw(), p.onGround(), body.condition().food(), p.inWater());
    }
}
