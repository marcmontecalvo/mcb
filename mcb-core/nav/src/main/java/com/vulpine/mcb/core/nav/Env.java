package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the walk's parts share: the ports, the seams to reach, this tick's
 * facts and block changes, and the order / plan id counter. One per navigator.
 */
final class Env {
    private static final int ID_LIMIT = 80;

    final String bodyId;
    final NavPorts ports;
    final Stances stances;
    final Sight sight;
    /** This tick's facts; set at the start of every tick by the navigator. */
    RouteGeometry.Reader facts = (x, y, z) -> null;
    /**
     * What a plan reads. It follows {@link #facts} so a plan that searches over several ticks
     * sees the world as it is now, never a reader that was valid only during an earlier tick.
     */
    final RouteGeometry.Reader live = (x, y, z) -> facts.cell(x, y, z);
    /** Cells that changed since the last tick, in the order they changed. */
    final List<Cell> changes = new ArrayList<>();
    /** The edges this body failed on, across its walks: priced on every plan, forgiven when walked or changed. */
    final EdgeHistory history = new EdgeHistory();
    /** The running walk's purpose, from its rules; empty while idle or untagged. */
    String purpose = "";
    private int counter;

    Env(String bodyId, NavPorts ports, Stances stances, Sight sight) {
        this.bodyId = bodyId;
        this.ports = ports;
        this.stances = stances;
        this.sight = sight;
    }

    /** {@code <bodyId>:<kind>:<n>}, in the characters the motors accept and at most 80 of them. */
    String id(String kind) {
        counter++;
        String suffix = ":" + kind + ":" + counter;
        String body = bodyId.replaceAll("[^A-Za-z0-9_.:-]", "_");
        if (body.length() + suffix.length() > ID_LIMIT) body = body.substring(0, ID_LIMIT - suffix.length());
        return body + suffix;
    }

    /**
     * Fields are name, value pairs; the order is kept so logs read the same every run. While a walk with a
     * purpose runs, every event ends with it, so a log can tell a pickup's replans from a chest fetch's.
     */
    void emit(String name, Object... pairs) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) fields.put((String) pairs[i], pairs[i + 1]);
        if (!purpose.isEmpty()) fields.put("purpose", purpose);
        ports.events().event(name, fields);
    }

    /** A route order {@code id} ended as status says; the motor's detail goes with it when it gave one. */
    void routeFinished(String id, MotorStatus s) {
        String state = s.state().name().toLowerCase(Locale.ROOT);
        if (s.detail().isEmpty()) emit("native_route_finished", "route_id", id, "state", state, "reason", s.reason());
        else emit("native_route_finished", "route_id", id, "state", state, "reason", s.reason(), "detail", s.detail());
    }

    /** Has the body arrived? Decided here, from the real pose, never by a motor's DONE. */
    boolean arrived(Goal goal, Frame f) {
        return switch (goal) {
            case Goal.StandOn s -> Arrival.stands(s.cells()::contains, f.pose, f.body, f.geometry);
            case Goal.Near n -> Arrival.stands(n::contains, f.pose, f.body, f.geometry);
            case Goal.Reach r -> goalHolds(r) || Arrival.reach(r, f.pose, f.body, stances);
            case Goal.ReachAny any -> any.targets().stream().allMatch(t -> goalHolds(any.reach(t))) || Arrival.reach(any, f.pose, f.body, stances);
        };
    }

    /**
     * Arrived, and nothing left to do about where in the cell it stands: what a stance is good for (who can
     * reach what from it) is worked out from its centre, so a body told to stand there comes to rest on it.
     * Water and climbables have no centring.
     */
    boolean settled(Goal goal, Frame f) {
        return arrived(goal, f) && !(goal instanceof Goal.StandOn && f.pose.onGround() && !f.body.inWater()
            && (Arrival.moving(f.body) || Arrival.offCentre(f.pose) > Orders.CENTRE_RADIUS));
    }

    /**
     * A reach goal whose work is already done is complete, not unreachable: a block to break that is
     * gone (air or a fluid, as the reach unit's break check reads it; all of them, when it is any of
     * many) or a block to place that is already there. Decided from the goal and the live cell, not from the reach unit's refusal
     * counts: a count mixes "nothing to do" with real refusals, the cell state does not. An unloaded
     * cell proves nothing.
     */
    private boolean goalHolds(Goal.Reach r) {
        String state = ports.terrain().world().state(r.target());
        if (state == null) return false;
        return switch (r.purpose()) {
            case BREAK -> BlockState.isAir(state) || ports.terrain().blocks().liquid(state);
            case PLACE -> state.equals(r.state());
            case USE, USE_ABOVE, USE_FRONT, USE_BACK, HANG, FILL -> false;
        };
    }
}
