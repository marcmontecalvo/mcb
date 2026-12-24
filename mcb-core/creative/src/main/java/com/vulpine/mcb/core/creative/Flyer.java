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

    /** Why a flight stopped short of another body: the way itself is open. */
    static final String TRAFFIC = "traffic";

    private final Body body;
    private final Traffic traffic;
    private List<Cell> path = List.of();
    private int next;
    private int leg;
    private Action action;
    private String reason = "";

    public Flyer(Body body) {
        this(body, new Traffic());
    }

    /** One of a crew: it stops before it runs into another. */
    Flyer(Body body, Traffic traffic) {
        this.body = body;
        this.traffic = traffic;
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
        return tick(air, air);
    }

    /** {@code blocks} is the air without the others in it: one far ahead is gone by the time the body gets there. */
    State tick(Air air, Air blocks) {
        if (action != null) {
            switch (action.status()) {
                case RUNNING -> {
                    boolean open = blocks.clear(feet(body), Air.centre(path.get(leg)));
                    if (open && advance()) return State.FLYING;
                    body.cancel();
                    return blocked(open ? TRAFFIC : "way_blocked");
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
        if (next >= path.size()) {
            traffic.hold(body.id(), feet(body));
            return State.ARRIVED;
        }
        leg = FlyPath.leg(air, feet(body), path, next);
        if (leg < 0) return blocked(FlyPath.leg(blocks, feet(body), path, next) < 0 ? "way_blocked" : TRAFFIC);
        if (!advance()) return blocked(TRAFFIC);
        action = body.goTo(new Goal.StandOn(new TreeSet<>(List.of(path.get(leg)))));
        return action.status() == Action.Status.FAILED ? blocked(action.reason()) : State.FLYING;
    }

    /** Whether the rest of the way is still open in this air. */
    boolean clearOf(Air air) {
        for (int i = leg; i < path.size(); i++) {
            if (!air.clear(i == leg ? feet(body) : Air.centre(path.get(i - 1)), Air.centre(path.get(i)))) return false;
        }
        return true;
    }

    private boolean advance() {
        return traffic.advance(body.id(), feet(body), Air.centre(path.get(leg)));
    }

    private State blocked(String why) {
        traffic.hold(body.id(), feet(body));
        action = null;
        path = List.of();
        next = 0;
        reason = why;
        return State.BLOCKED;
    }
}
