package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.GlideMotor;
import com.vulpine.mcb.body.LeapMotor;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.TideMotor;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.nav.FlightOrder;
import com.vulpine.mcb.core.nav.LeapOrder;
import com.vulpine.mcb.core.nav.MotorPort;
import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.NavFacts;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.nav.RouteOrder;
import com.vulpine.mcb.core.nav.Spot;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.nav.TideOrder;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * nav's {@link MotorPort} over a simulated player: the real {@link RouteMotor} for walking, the real {@link LeapMotor} and
 * {@link GlideMotor}, and a driver with the mod's StepMotor rules for terrain edits. One order runs at a time. Ticked
 * after the navigator and before the player's physics, as in the mod.
 */
public final class SimMotors implements MotorPort {
    private final MotorBody body;
    private final NavTerrain terrain;
    private final Supplier<WalkRules> walking;
    private final Doors doors;
    private MotorStatus.Kind kind = MotorStatus.Kind.NONE;
    private String id = "";
    private RouteMotor route;
    /** The cells of the running route. */
    private List<Cell> cells = List.of();
    private StepDriver step;
    private LeapMotor leap;
    private GlideMotor flight;
    private TideMotor tide;
    /** What a leap or a flight tilts the view by this tick. */
    private double airTilt;
    private WalkRules rules = WalkRules.OPEN;

    /** walking: the running walk's rules, read when an order starts. */
    public SimMotors(MotorBody body, NavTerrain terrain, Supplier<WalkRules> walking) {
        this.body = body;
        this.terrain = terrain;
        this.walking = walking;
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

    @Override
    public String startFlight(FlightOrder order) {
        begin(MotorStatus.Kind.FLIGHT, order.id());
        flight = new GlideMotor(order.id(), point(order.target()), order.rockets());
        return "";
    }

    @Override
    public String startTide(TideOrder order) {
        try {
            var motor = new TideMotor(order.id(), order.points().stream().map(SimMotors::point).toList(), order.level());
            begin(MotorStatus.Kind.TIDE, order.id());
            tide = motor;
        } catch (IllegalArgumentException refused) {
            return refused.getMessage();
        }
        return "";
    }

    /** The new order replaces the running one; a leap or a flight too far gone to break off comes down first. */
    private void begin(MotorStatus.Kind started, String orderId) {
        route = null;
        step = null;
        endTide("replaced");
        if (leap != null && !leap.committed()) leap = null;
        if (flight != null && flight.active()) flight.stop("replaced");
        kind = started;
        id = orderId;
        rules = walking.get();
    }

    @Override
    public String strike(String uuid) {
        return body.strike(uuid);
    }

    @Override
    public void cancel(String reason) {
        if (active()) edge.begin();
        if (route != null) {
            if (route.active()) route.stop(reason);
            route.release();
        }
        if (step != null && step.active()) step.stop(reason);
        if (leap != null && leap.driving()) leap.stop(reason);
        if (flight != null && flight.active()) flight.stop(reason);
        endTide(reason);
    }

    private void endTide(String reason) {
        if (tide == null || !tide.active()) return;
        tide.stop(reason);
        body.lower();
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
            case TIDE -> {
                var raw = tide.status();
                yield new MotorStatus(kind, id, state(String.valueOf(raw.get("state"))), String.valueOf(raw.get("reason")),
                    (Integer) raw.get("next_index"), List.of(), List.of());
            }
            case STEP -> new MotorStatus(kind, id, step.active() ? MotorStatus.State.FOLLOWING : step.ready() ? MotorStatus.State.EDITS_READY
                : MotorStatus.State.NEEDS_REPLAN, step.failure(), 0, step.placed(), step.broken());
            case LEAP, FLIGHT -> {
                var raw = kind == MotorStatus.Kind.LEAP ? leap.status() : flight.status();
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

    /** After a walk that was called off. */
    private final com.vulpine.mcb.body.EdgeCatch edge = new com.vulpine.mcb.body.EdgeCatch();

    /** An order is under way, or a leap too far gone to break off is coming down. */
    public boolean active() {
        return (route != null && route.active()) || (step != null && step.active()) || (leap != null && leap.driving())
            || (flight != null && flight.driving()) || riding();
    }

    /** What the body holds this tick; handsBusy: it is mining or using something and must not be pulled off it. */
    public Controls tick(boolean handsBusy) {
        doors.closeBehind();
        if (!active()) {
            RouteMotor.Input in = handsBusy || !edge.live() ? null : edge.next(pose(), new RouteGeometry(NavFacts.reader(terrain, Set.of())));
            return in == null ? treadWater(handsBusy) : new Controls(in.forward(), in.yaw(), in.jump(), in.sprint(), in.sneak());
        }
        edge.end();
        doors.openNear(rules.keepShut());
        if (route != null) doors.switchNear(cells.subList(Math.min((Integer) route.status().get("next_index"), cells.size()), cells.size()), rules.keepShut());
        // Powder snow is a floor under leather boots, as the plan saw it.
        RouteGeometry.Reader facts = com.vulpine.mcb.body.PowderSnowFloor.of(NavFacts.reader(terrain, rules), body.condition().frost().leatherBoots(), body.condition().frost().inPowderSnow());
        facts = com.vulpine.mcb.body.HotFloor.of(facts, pose().x(), pose().y(), pose().z());
        if (flying()) return fly(facts);
        if (leap != null && leap.driving()) return leap(facts);
        if (riding()) return ride(facts);
        if (step != null) return step.tick(facts);
        route.others(body.others());
        RouteMotor.Input in = route.tick(pose(), new RouteGeometry(facts), body.condition().fall());
        return route.active() ? new Controls(in.forward(), in.yaw(), in.jump(), in.sprint(), in.sneak()) : Controls.STOP;
    }

    /** Degrees the view tilts this tick: a step aims at its work, everything else levels it. */
    public double tilt() {
        return step != null && step.active() ? step.tilt() : flying() || riding() || leap != null && leap.driving() ? airTilt : RouteMotor.levelPitch(body.pitch());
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
        airTilt = in.tilt();
        return leap.driving() ? new Controls(in.forward(), in.turn(), in.jump(), in.sprint(), false) : Controls.STOP;
    }

    /** A leap or a flight has the body in the air. */
    public boolean aloft() { return leap != null && leap.committed() || flight != null && flight.committed(); }

    private boolean flying() { return flight != null && flight.driving(); }

    private boolean riding() { return tide != null && tide.active(); }

    private Controls ride(RouteGeometry.Reader facts) {
        PlayerPhysics p = body.physics();
        TideMotor.Input in = tide.tick(new TideMotor.Body(p.x(), p.y(), p.z(), p.vx(), p.vy(), p.vz(), p.yaw(), body.pitch(), p.onGround(),
            p.inWater()), new RouteGeometry(facts), body);
        airTilt = in.tilt();
        return new Controls(in.forward(), in.turn(), in.jump(), in.forward() > 0, false);
    }

    private Controls fly(RouteGeometry.Reader facts) {
        PlayerPhysics p = body.physics();
        GlideMotor.Input in = flight.tick(new GlideMotor.Body(p.x(), p.y(), p.z(), p.vx(), p.vy(), p.vz(), p.yaw(), body.pitch(), p.onGround(),
            p.inWater(), p.gliding().flying()), terrain, facts, body);
        airTilt = in.tilt();
        return Controls.STOP.withTurn(in.turn()).withJump(in.jump());
    }

    private static RouteMotor.Point point(Spot s) { return new RouteMotor.Point(s.x(), s.y(), s.z()); }

    private RouteMotor.Pose pose() {
        PlayerPhysics p = body.physics();
        return new RouteMotor.Pose(p.x(), p.y(), p.z(), p.vx(), p.vz(), p.yaw(), p.onGround(), body.condition().food(), p.inWater());
    }
}
