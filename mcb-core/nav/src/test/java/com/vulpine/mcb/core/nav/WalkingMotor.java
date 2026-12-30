package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;

/**
 * A deterministic stand-in for the real motors over a MemoryWorld and a FakeBody: it walks the
 * route at 0.21 blocks a tick, applies a step's edits to the world and moves the body through a
 * gap. The test calls {@link #tick()} after the navigator, as the server does.
 */
final class WalkingMotor implements MotorPort {
    static final double SPEED = 0.21;
    static final int GAP_TICKS = 6;

    private final MemoryWorld world;
    private final FakeBody body;
    private MotorStatus status = MotorStatus.IDLE;
    private RouteOrder route;
    private StepOrder step;
    private LeapOrder gap;
    private int stepTicks, gapTicks, nextIndex;
    private int failIndex = -1;
    private String failReason = "", failDetail = "";
    private String failStep = "";
    private Cell refuseColumn;
    private String refuseCode = "";
    private int refusals;
    private double gapFromX, gapFromZ;

    WalkingMotor(MemoryWorld world, FakeBody body) {
        this.world = world;
        this.body = body;
    }

    /** The next route ends NEEDS_REPLAN with this reason as soon as the motor heads for point index. */
    WalkingMotor failNextRouteAt(int index, String reason) {
        return failNextRouteAt(index, reason, "");
    }

    /** The next step ends NEEDS_REPLAN with this reason before it has done anything. */
    WalkingMotor failNextStep(String reason) {
        failStep = reason;
        return this;
    }

    /** As above, with the detail a real motor gives a swept stop: where it gave up and the body's pose. */
    WalkingMotor failNextRouteAt(int index, String reason, String detail) {
        failIndex = index;
        failReason = reason;
        failDetail = detail;
        return this;
    }

    /** The next {@code times} route orders over this column are refused with this code, as a motor refuses a spot the map had wrong. */
    WalkingMotor refuseRoutesThrough(Cell column, String code, int times) {
        refuseColumn = column;
        refuseCode = code;
        refusals = times;
        return this;
    }

    @Override public String startRoute(RouteOrder order) {
        if (refuseColumn != null && refusals > 0 && !order.centerOnly()
            && order.points().stream().anyMatch(p -> p.x() == refuseColumn.x() && p.z() == refuseColumn.z())) {
            refusals--;
            return refuseCode;
        }
        clear();
        route = order;
        nextIndex = 1;
        status = new MotorStatus(MotorStatus.Kind.ROUTE, order.id(), MotorStatus.State.FOLLOWING, "", nextIndex, List.of(), List.of());
        return "";
    }

    @Override public String startStep(StepOrder order) {
        clear();
        step = order;
        status = new MotorStatus(MotorStatus.Kind.STEP, order.id(), MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of());
        return "";
    }

    @Override public String startLeap(LeapOrder order) {
        clear();
        gap = order;
        gapFromX = body.pose().x();
        gapFromZ = body.pose().z();
        status = new MotorStatus(MotorStatus.Kind.LEAP, order.id(), MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of());
        return "";
    }

    /** It has no wings: a test of flights scripts its motor. */
    @Override public String startFlight(FlightOrder order) { return "no_flights"; }

    @Override public String startTide(TideOrder order) { return "no_rides"; }

    /** Walks through entities, so a hit changes nothing here: it lands. */
    @Override public String strike(String uuid) { return ""; }

    @Override public void cancel(String reason) {
        clear();
        status = new MotorStatus(status.kind(), status.id(), MotorStatus.State.NEEDS_REPLAN, reason, status.nextIndex(), List.of(), List.of());
    }

    @Override public MotorStatus status() { return status; }

    void tick() {
        if (status.state() != MotorStatus.State.FOLLOWING) return;
        if (route != null) tickRoute();
        else if (step != null) tickStep();
        else if (gap != null) tickGap();
    }

    private void clear() {
        route = null;
        step = null;
        gap = null;
        stepTicks = 0;
        gapTicks = 0;
    }

    private void finish(MotorStatus.State state, String reason, List<Cell> placed, List<Cell> broken) {
        status = new MotorStatus(status.kind(), status.id(), state, reason, nextIndex, placed, broken);
        clear();
    }

    private void tickRoute() {
        if (route.centerOnly()) {
            Spot p = route.points().get(0);
            body.at(p.x() + .5, p.y(), p.z() + .5);
            finish(MotorStatus.State.DONE, "", List.of(), List.of());
            return;
        }
        if (failIndex >= 0 && nextIndex >= failIndex) {
            String reason = failReason, detail = failDetail;
            failIndex = -1;
            failDetail = "";
            status = new MotorStatus(status.kind(), status.id(), MotorStatus.State.NEEDS_REPLAN, reason, nextIndex,
                List.of(), List.of(), detail);
            clear();
            return;
        }
        Spot target = route.points().get(nextIndex);
        RouteGeometry g = new RouteGeometry(TestFacts.of(world));
        RouteMotor.Point point = new RouteMotor.Point(target.x(), target.y(), target.z());
        if (!(g.standable(point) || g.climbable(point) || g.swimSurface(point) || g.submergedStance(point))) {
            finish(MotorStatus.State.NEEDS_REPLAN, "route_target_unknown_or_changed", List.of(), List.of());
            return;
        }
        Pose p = body.pose();
        double dx = target.x() + .5 - p.x(), dz = target.z() + .5 - p.z();
        double d = Math.hypot(dx, dz);
        if (dx == 0 && dz == 0 && g.submergedStance(point)) {
            double dy = target.y() - p.y();
            double stepY = target.y() < p.y() ? 0.16 : 0.125;
            if (Math.abs(dy) <= stepY) {
                body.at(target.x() + .5, target.y(), target.z() + .5);
                nextIndex++;
            } else {
                body.at(p.x(), p.y() + Math.signum(dy) * stepY, p.z());
            }
        } else if (d <= SPEED) {
            body.at(target.x() + .5, target.y(), target.z() + .5);
            nextIndex++;
        } else {
            body.at(p.x() + dx / d * SPEED, target.y(), p.z() + dz / d * SPEED);
        }
        if (nextIndex >= route.points().size()) {
            nextIndex = route.points().size() - 1;
            finish(MotorStatus.State.DONE, "", List.of(), List.of());
        } else {
            status = new MotorStatus(MotorStatus.Kind.ROUTE, status.id(), MotorStatus.State.FOLLOWING, "", nextIndex, List.of(), List.of());
        }
    }

    private void tickStep() {
        if (!failStep.isEmpty()) {
            String reason = failStep;
            failStep = "";
            finish(MotorStatus.State.NEEDS_REPLAN, reason, List.of(), List.of());
            return;
        }
        stepTicks++;
        if (stepTicks == 1) {
            for (Cell c : step.breaks()) world.set(c, "minecraft:air");
            String solid = step.rules().materials().isEmpty() ? "minecraft:cobblestone" : step.rules().materials().get(0);
            for (Cell c : step.places()) world.set(c, step.scaffold().contains(c) ? "minecraft:scaffolding" : solid);
            return;
        }
        if (step.kind().equals("pillar") || step.kind().equals("downward")) {
            body.at(step.target().x() + .5, step.target().y(), step.target().z() + .5);
        }
        finish(MotorStatus.State.EDITS_READY, "", new ArrayList<>(step.places()), new ArrayList<>(step.breaks()));
    }

    private void tickGap() {
        gapTicks++;
        double t = gapTicks / (double) GAP_TICKS;
        Spot to = gap.target();
        body.at(gapFromX + (to.x() + .5 - gapFromX) * t, to.y(), gapFromZ + (to.z() + .5 - gapFromZ) * t);
        if (gapTicks >= GAP_TICKS) finish(MotorStatus.State.DONE, "", List.of(), List.of());
    }
}
