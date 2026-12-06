package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Players;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Kind {@code goto}: {@code {target: {pos: [x, y, z]} | {player: name}, radius?: 0..32 (2), hint?: [x, y, z]}}. Every
 * body walks to within {@code radius} of the place, or of the player wherever they walk meanwhile (their last seen place
 * when they get out of sight); beside a player counts once they have stayed there {@link #SETTLE_TICKS}, so a player who
 * walks on is gone after. It ends when every body has arrived or has no way there; the first that has none makes it
 * FAILED with the navigator's reason.
 */
public final class GotoJob implements Job {
    public static final String KIND = "goto";
    /** A player who stays beside the body this long has stopped where they were going. */
    static final long SETTLE_TICKS = 20;

    private static final class Traveller {
        final Walker walker;
        String status = "walking";
        String reason = "", detail = "";
        double gap;
        /** The tick the body got beside the goal, -1 while it is not. */
        long reachedAt = -1;

        Traveller(Body body, WalkRules rules) {
            walker = new Walker(body, rules);
        }
    }

    private final String id;
    private final WalkRules rules;
    /** One of the two is null. */
    private final Cell place;
    private final Target target;
    private final double radius;
    private final List<Traveller> travellers = new ArrayList<>();
    private JobStatus status = JobStatus.RUNNING;
    private String reason = "";
    private String detail;

    private GotoJob(JobRequest request, JobContext context, Players players) {
        this.id = request.id();
        this.rules = Walker.rules(id, context);
        var payload = request.payload();
        var to = JobPayload.object(payload.get("target"), "target");
        if (to.containsKey("pos") == to.containsKey("player")) throw JobPayload.bad("target");
        place = to.containsKey("pos") ? JobPayload.cell(to.get("pos"), "target") : null;
        target = place != null ? null : Target.read(payload, JobPayload.text(to, "player"), players, context.world());
        Object asked = payload.get("radius");
        radius = asked == null ? 2 : JobPayload.number(asked, "radius", 0, Goal.Near.MAX_RADIUS);
        detail = "to " + label();
    }

    public static JobFactory factory(Players players) {
        return (request, context) -> new GotoJob(request, context, players);
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }

    @Override
    public void join(Body body) {
        travellers.add(new Traveller(body, rules));
    }

    @Override
    public void leave(String bodyId) {
        travellers.removeIf(t -> {
            boolean it = t.walker.body().id().equals(bodyId);
            if (it) t.walker.stop();
            return it;
        });
    }

    @Override
    public void cancel(String why) {
        end(JobStatus.CANCELLED, why, "stopped on the way to " + label());
    }

    @Override
    public void tick(long tick) {
        if (status.terminal()) return;
        if (travellers.isEmpty()) {
            end(JobStatus.FAILED, "no_bodies", "nobody is left to go to " + label());
            return;
        }
        if (target != null) {
            target.look(tick, travellers.stream().map(t -> t.walker.body()).toList());
            if (!target.known()) {
                end(JobStatus.FAILED, "not_seen", "I can't see " + target.name());
                return;
            }
        }
        detail = "to " + label();
        Goal.Near goal = Goal.near(goal(), radius);
        for (Traveller t : travellers) step(t, goal, tick);
        if (travellers.stream().anyMatch(t -> t.status.equals("walking"))) return;
        Traveller failed = travellers.stream().filter(t -> t.status.equals("failed")).findFirst().orElse(null);
        if (failed != null) {
            end(JobStatus.FAILED, failed.reason, "to " + label() + ": " + failed.reason
                + (failed.detail.isEmpty() ? "" : " (" + failed.detail + ")"));
        } else if (target != null && target.elsewhere() != null) {
            end(JobStatus.FAILED, "target_left_dimension", target.name() + " went to " + target.elsewhere());
        } else {
            end(JobStatus.DONE, "", "at " + label());
        }
    }

    private void step(Traveller t, Goal.Near goal, long tick) {
        Walker walker = t.walker;
        Action ended = walker.ended();
        if (ended != null && ended.status() == Action.Status.FAILED) {
            t.status = "failed";
            t.reason = ended.reason();
            t.detail = ended.detail();
        }
        if (t.status.equals("walking")) {
            // The walk decides that it got there; what it got to is the goal it had then.
            boolean moved = !goal.equals(walker.goal());
            if (ended != null && (!moved || near(t, goal))) t.reachedAt = tick;
            if (t.reachedAt == tick && settle() == 0) t.status = "arrived";
            else if (walker.walking()) walker.turn(goal);
            else if (t.reachedAt < 0) walker.start(goal);
            else if (!near(t, goal)) {
                // They walked on: after them again.
                t.reachedAt = -1;
                walker.start(goal);
            } else if (tick - t.reachedAt >= settle()) t.status = "arrived";
        }
        walker.clock(tick);
        t.gap = walker.body().pose().distanceTo(goal.centre());
    }

    /**
     * How long a body stays beside the goal before it counts as there. A place stays put; a player beside the body as
     * they set off is not where they are going, so the body keeps with them until they have stopped. Where somebody out
     * of sight was last seen does not move either.
     */
    private long settle() {
        return place != null || !target.seen() ? 0 : SETTLE_TICKS;
    }

    /** Close enough to a player who moved a step while the body arrived. */
    private static boolean near(Traveller t, Goal.Near goal) {
        return Walker.inside(Goal.near(goal.centre(), goal.radius() + 1), t.walker.body().pose());
    }

    private Cell goal() {
        return place != null ? place : target.cell();
    }

    private String label() {
        return place != null ? place.x() + " " + place.y() + " " + place.z() : target.name();
    }

    private void end(JobStatus to, String why, String text) {
        if (status.terminal()) return;
        status = to;
        reason = why;
        detail = text;
        travellers.forEach(t -> t.walker.stop());
    }

    @Override
    public Map<String, Object> snapshot() {
        var out = new LinkedHashMap<String, Object>();
        long there = travellers.stream().filter(t -> t.status.equals("arrived")).count();
        out.put("stage", status == JobStatus.DONE ? "arrived" : status.terminal() ? "ended" : "walking");
        out.put("detail", detail);
        out.put("reason", reason);
        out.put("done", (int) there);
        out.put("total", travellers.size());
        out.put("radius", radius);
        if (goal() != null) out.put("goal", JobPayload.cellList(goal()));
        if (target != null) {
            out.put("target", target.name());
            out.put("seen", target.seen());
            out.put("online", target.online());
            if (target.elsewhere() != null) out.put("target_dimension", target.elsewhere());
        }
        if (!travellers.isEmpty()) out.put("gap", Walker.tenths(travellers.getFirst().gap));
        long idle = travellers.stream().mapToLong(t -> t.walker.idle()).max().orElse(0);
        out.put("idle_ticks", idle);
        out.put("stalled", idle >= Walker.STALL_TICKS);
        var bodies = new LinkedHashMap<String, Object>();
        for (Traveller t : travellers) {
            bodies.put(t.walker.body().id(), Map.of("status", t.status, "reason", t.reason,
                "gap", Walker.tenths(t.gap), "end_pose", Walker.at(t.walker.body().pose())));
        }
        out.put("bodies", bodies);
        return out;
    }
}
