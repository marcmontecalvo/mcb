package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.TreeSet;

/** Flies one body along a route in straight legs, and stops when the way is no longer open. */
public final class Flyer {
    public enum State { FLYING, ARRIVED, BLOCKED }

    private final Body body;
    private List<Cell> path = List.of();
    private int next;
    private int leg;
    private Action action;
    private String reason = "";

    public Flyer(Body body) {
        this.body = body;
    }

    public static Vec feet(Body body) {
        Pose pose = body.pose();
        return new Vec(pose.x(), pose.y(), pose.z());
    }

    public void follow(List<Cell> route) {
        path = List.copyOf(route);
        next = 0;
        action = null;
        reason = "";
    }

    /** Why the last route was BLOCKED. */
    public String reason() {
        return reason;
    }

    public State tick(Air air) {
        if (action != null) {
            switch (action.status()) {
                case RUNNING -> {
                    if (air.clear(feet(body), Air.centre(path.get(leg)))) return State.FLYING;
                    body.cancel();
                    return blocked("way_blocked");
                }
                case FAILED -> {
                    return blocked(action.reason());
                }
                case DONE -> {
                    next = leg + 1;
                    action = null;
                }
            }
        }
        if (next >= path.size()) return State.ARRIVED;
        leg = FlyPath.leg(air, feet(body), path, next);
        if (leg < 0) return blocked("way_blocked");
        action = body.goTo(new Goal.StandOn(new TreeSet<>(List.of(path.get(leg)))));
        return action.status() == Action.Status.FAILED ? blocked(action.reason()) : State.FLYING;
    }

    private State blocked(String why) {
        action = null;
        path = List.of();
        next = 0;
        reason = why;
        return State.BLOCKED;
    }
}
