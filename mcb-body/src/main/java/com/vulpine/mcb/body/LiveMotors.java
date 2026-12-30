package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.nav.FlightOrder;
import com.vulpine.mcb.core.nav.LeapOrder;
import com.vulpine.mcb.core.nav.MotorPort;
import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.NavFacts;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.nav.RouteOrder;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.nav.TideOrder;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * nav's {@link MotorPort} over one body's motor slots: the navigator's orders become the same RouteMotor, StepMotor,
 * LeapMotor and GlideMotor the bridge's follow ops run ({@link MotorOrders}), ticked by the body's tail after the navigator.
 * The motors read nav's own facts ({@link NavFacts}) so they judge the same cells the planner did, and open doors
 * except the ones the walk keeps shut. No decisions here.
 */
final class LiveMotors implements MotorPort {
    private final BodyRuntime runtime;
    private final NavTerrain terrain;
    /** The running walk's rules, read at each order (they change between walks). */
    private final Supplier<WalkRules> walking;
    private final LiveDoors iron;
    private MotorStatus.Kind kind = MotorStatus.Kind.NONE;

    LiveMotors(BodyRuntime runtime, NavTerrain terrain, Supplier<WalkRules> walking) {
        this.runtime = runtime;
        this.terrain = terrain;
        this.walking = walking;
        this.iron = new LiveDoors(terrain);
    }

    @Override
    public String startRoute(RouteOrder order) {
        try {
            var motor = MotorOrders.route(order);
            var rules = walking.get();
            iron.begin(order.points().stream().map(s -> new Cell(s.x(), (int) Math.floor(s.y()), s.z())).toList(), rules.keepShut());
            runtime.walkRoute(motor, () -> NavFacts.reader(terrain, rules), positions(rules.keepShut()), iron);
        } catch (IllegalArgumentException refused) {
            return refused.getMessage();
        }
        kind = MotorStatus.Kind.ROUTE;
        return "";
    }

    @Override
    public String startStep(StepOrder order) {
        try {
            var motor = new StepMotor(MotorOrders.step(order));
            var rules = walking.get();
            runtime.walkStep(motor, () -> NavFacts.reader(terrain, rules), positions(rules.keepShut()));
        } catch (IllegalArgumentException refused) {
            return refused.getMessage();
        }
        kind = MotorStatus.Kind.STEP;
        return "";
    }

    @Override
    public String startLeap(LeapOrder order) {
        try {
            var motor = MotorOrders.leap(order);
            var rules = walking.get();
            runtime.walkLeap(motor, () -> NavFacts.reader(terrain, rules), positions(rules.keepShut()));
        } catch (IllegalArgumentException refused) {
            return refused.getMessage();
        }
        kind = MotorStatus.Kind.LEAP;
        return "";
    }

    @Override
    public String startFlight(FlightOrder order) {
        var rules = walking.get();
        runtime.walkFlight(MotorOrders.flight(order), () -> NavFacts.reader(terrain, rules), positions(rules.keepShut()));
        kind = MotorStatus.Kind.FLIGHT;
        return "";
    }

    @Override
    public String startTide(TideOrder order) {
        try {
            var motor = MotorOrders.tide(order);
            var rules = walking.get();
            runtime.walkTide(motor, () -> NavFacts.reader(terrain, rules), positions(rules.keepShut()));
        } catch (IllegalArgumentException refused) {
            return refused.getMessage();
        }
        kind = MotorStatus.Kind.TIDE;
        return "";
    }

    @Override
    public String strike(String uuid) {
        var player = runtime.player();
        return player == null ? "not_found" : BodyEntity.shove(player, uuid);
    }

    @Override
    public void cancel(String reason) {
        runtime.walkStop(reason);
    }

    /** The last order's slot; IDLE before any order, or once a bridge follow op took the slots. */
    @Override
    public MotorStatus status() {
        var raw = runtime.walkStatus(kind);
        return raw == null ? MotorStatus.IDLE : MotorOrders.status(kind, raw);
    }

    private static Set<BlockPos> positions(Set<Cell> cells) {
        var out = new HashSet<BlockPos>();
        for (Cell c : cells) out.add(new BlockPos(c.x(), c.y(), c.z()));
        return Set.copyOf(out);
    }
}
