package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.FlySpeed;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A creative body's way of getting around: it flies, the way a creative player does, straight at the stand at flying
 * speed ({@link FlySpeed}) with no gravity and no route. Only for a body that is itself in creative mode; every other body walks
 * ({@link Walks}). Server thread only.
 */
final class Flights {
    private final Map<String, Flight> flights = new LinkedHashMap<>();

    /** The cell a creative body flies to: the stand cell nearest the feet, or the centre of a "near" goal. */
    static Cell target(Goal goal, Cell from) {
        if (goal instanceof Goal.Near n) return n.centre();
        Cell best = null;
        long bestD = Long.MAX_VALUE;
        for (Cell c : ((Goal.StandOn) goal).cells()) {
            long dx = c.x() - from.x(), dy = c.y() - from.y(), dz = c.z() - from.z();
            long d = dx * dx + dy * dy + dz * dz;
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        return best;
    }

    /** A flight can serve this goal: a stand to be on, or a place to be near. */
    static boolean serves(Goal goal) {
        return goal instanceof Goal.StandOn || goal instanceof Goal.Near;
    }

    /** Starts a flight for this body, ending the one it had. */
    Action fly(BodyRuntime runtime, Goal goal) {
        cancel(runtime.bodyId(), "replaced");
        ServerPlayer p = runtime.player();
        Cell from = p == null ? new Cell(0, 0, 0) : new Cell((int) Math.floor(p.getX()), (int) Math.floor(p.getY()), (int) Math.floor(p.getZ()));
        Cell to = target(goal, from);
        var flight = new Flight(runtime, to);
        if (to == null) flight.fail("unreachable", "nothing to fly to");
        else flights.put(runtime.bodyId(), flight);
        return flight;
    }

    /** Stops hovering, as a player does before walking on: a body that flies has no ground under it to walk from. */
    static void land(ServerPlayer p) {
        if (p == null || !p.getAbilities().flying) return;
        p.getAbilities().flying = false;
        p.onUpdateAbilities();
    }

    boolean flying(String bodyId) {
        var f = flights.get(bodyId);
        return f != null && f.status == Action.Status.RUNNING;
    }

    void cancel(String bodyId, String why) {
        var f = flights.remove(bodyId);
        if (f != null && f.status == Action.Status.RUNNING) f.fail("cancelled", why);
    }

    void cancelAll(String why) {
        for (var id : new ArrayList<>(flights.keySet())) cancel(id, why);
    }

    /** One tick: every flight a step closer; a flight whose body is not ready ends. */
    void tick() {
        for (var id : new ArrayList<>(flights.keySet())) {
            var f = flights.get(id);
            var runtime = f.runtime;
            ServerPlayer p = runtime.player();
            if (p == null || !runtime.ready() || !p.isCreative()) {
                f.fail("body_not_ready", "the body cannot fly");
                flights.remove(id);
                continue;
            }
            f.step(p);
            if (f.status != Action.Status.RUNNING) flights.remove(id);
        }
    }

    /** One flight: a straight line to the target, at flying speed. */
    static final class Flight implements Action {
        private final BodyRuntime runtime;
        private final double tx, ty, tz;
        private Status status = Status.RUNNING;
        private String reason = "";
        private String detail = "";

        Flight(BodyRuntime runtime, Cell target) {
            this.runtime = runtime;
            tx = target == null ? 0 : target.x() + .5;
            ty = target == null ? 0 : target.y();
            tz = target == null ? 0 : target.z() + .5;
        }

        @Override public Status status() { return status; }
        @Override public String reason() { return reason; }
        @Override public String detail() { return detail; }

        void fail(String why, String text) {
            status = Status.FAILED;
            reason = why;
            detail = text;
        }

        void step(ServerPlayer p) {
            var abilities = p.getAbilities();
            if (!abilities.flying) {
                abilities.mayfly = true;
                abilities.flying = true;
                p.onUpdateAbilities();
            }
            double dx = tx - p.getX(), dy = ty - p.getY(), dz = tz - p.getZ();
            double k = FlySpeed.part(dx, dy, dz);
            Vec3 to;
            if (k >= 1) {
                to = new Vec3(tx, ty, tz);
                status = Status.DONE;
                detail = "flew to " + (int) Math.floor(tx) + "," + (int) Math.floor(ty) + "," + (int) Math.floor(tz);
            } else {
                to = new Vec3(p.getX() + dx * k, p.getY() + dy * k, p.getZ() + dz * k);
            }
            p.setDeltaMovement(Vec3.ZERO);
            p.setPos(to.x, to.y, to.z);
            p.connection.resetPosition();
            p.fallDistance = 0;
        }
    }
}
