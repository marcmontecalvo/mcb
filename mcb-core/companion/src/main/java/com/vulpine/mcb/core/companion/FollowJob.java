package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Players;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Kind {@code follow}: {@code {player, distance?: 2..8 (4), hint?: [x, y, z]}}. Every body keeps within its distance of
 * the player until the job is cancelled: the first at {@code distance}, each further one a block more. Out of sight they
 * go where the player was last seen and wait there. A failed walk is tried again a second later, for as long as it takes.
 * Ends by itself only when the player was never seen ({@code not_seen}), went to another dimension (after the bodies
 * reached the place they were last seen at: {@code target_left_dimension}), or no body is left ({@code no_bodies}).
 */
public final class FollowJob implements Job {
    public static final String KIND = "follow";

    /** Let out this much over the distance before walking again, so a body does not start for every step of the player. */
    private static final double SLACK = 1.0;
    private static final long RETRY_TICKS = 20;

    /** One body: its walk, and what became of the last one. */
    private static final class Follower {
        final Walker walker;
        long retryAt;
        String reason = "";
        String status = "waiting";
        double gap;
        /** Nowhere to go any more on this body's account: at the last place seen, or unable to get there. */
        boolean rests;
        /** The guard has the body: no walk is driven for it. */
        boolean suspended;

        Follower(Body body, WalkRules rules) {
            walker = new Walker(body, rules);
        }
    }

    private final String id;
    private final WalkRules rules;
    private final Players players;
    private final Target target;
    private final double distance;
    private final List<Follower> followers = new ArrayList<>();
    private JobStatus status = JobStatus.RUNNING;
    private String reason = "";
    private String detail;

    private FollowJob(JobRequest request, JobContext context, Players players) {
        this.id = request.id();
        this.rules = Walker.rules(id, context).withPurpose(WalkPurpose.FOLLOW);
        this.players = players;
        this.target = Target.read(request.payload(), JobPayload.text(request.payload(), "player"), players, context.world());
        Object asked = request.payload().get("distance");
        this.distance = asked == null ? 4 : JobPayload.whole(asked, "distance", 2, 8);
        this.detail = "looking for " + target.name();
    }

    public static JobFactory factory(Players players) {
        return (request, context) -> new FollowJob(request, context, players);
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }

    @Override
    public void join(Body body) {
        followers.add(new Follower(body, rules));
    }

    @Override
    public void leave(String bodyId) {
        followers.removeIf(f -> {
            boolean it = f.walker.body().id().equals(bodyId);
            if (it) f.walker.stop();
            return it;
        });
    }

    @Override
    public void cancel(String why) {
        end(JobStatus.CANCELLED, why, "stopped following " + target.name());
    }

    /** The walk is forgotten (the hub cancels it); the body keeps its place in the job. */
    @Override
    public void suspend(String bodyId, String reason) {
        for (Follower f : followers) {
            if (!f.walker.body().id().equals(bodyId)) continue;
            f.suspended = true;
            f.walker.forget();
        }
    }

    /** The next tick looks for the player afresh, with no memory of the last walk's failure. */
    @Override
    public void resume(String bodyId) {
        for (Follower f : followers) {
            if (!f.walker.body().id().equals(bodyId)) continue;
            f.suspended = false;
            f.retryAt = 0;
            f.reason = "";
        }
    }

    @Override
    public void tick(long tick) {
        if (status.terminal()) return;
        if (followers.isEmpty()) {
            end(JobStatus.FAILED, "no_bodies", "nobody is left to follow " + target.name());
            return;
        }
        target.look(tick, followers.stream().map(f -> f.walker.body()).toList());
        List<Follower> alive = followers.stream().filter(f -> !f.suspended && players.body(f.walker.body().id()).isPresent()).toList();
        if (alive.isEmpty()) return; // dead: they leave the job, or stand up again; or all with the guard
        if (!target.known()) {
            end(JobStatus.FAILED, "not_seen", "I can't see " + target.name());
            return;
        }
        for (Follower f : alive) step(f, tick, distance + followers.indexOf(f));
        if (target.elsewhere() != null && alive.stream().allMatch(f -> f.rests)) {
            end(JobStatus.FAILED, "target_left_dimension", target.name() + " went to " + target.elsewhere());
            return;
        }
        detail = detail(followers.getFirst());
    }

    private void step(Follower f, long tick, double keep) {
        Walker walker = f.walker;
        Action ended = walker.ended();
        if (ended != null) {
            f.reason = ended.reason();
            if (ended.status() == Action.Status.FAILED) f.retryAt = tick + RETRY_TICKS;
        }
        Goal.Near goal = Goal.near(target.cell(), keep);
        f.gap = target.gap(walker.body().pose());
        boolean far = f.gap > keep + SLACK && !Walker.inside(goal, walker.body().pose());
        f.rests = !walker.walking() && (!far || !f.reason.isEmpty());
        if (walker.walking()) walker.turn(goal);
        else if (far && tick >= f.retryAt && !(f.rests && target.elsewhere() != null)) walker.start(goal);
        walker.clock(tick);
        f.status = far || walker.walking() ? "following" : target.seen() ? "waiting" : "lost sight";
    }

    private String detail(Follower f) {
        return switch (f.status) {
            case "following" -> Math.round(f.gap) + " blocks from " + target.name() + (target.seen() ? "" : " (out of sight)")
                + (f.walker.walking() || f.reason.isEmpty() ? "" : ", no way there yet (" + f.reason + ")");
            case "waiting" -> "near " + target.name();
            default -> "where " + target.name() + " was";
        };
    }

    private void end(JobStatus to, String why, String text) {
        if (status.terminal()) return;
        status = to;
        reason = why;
        detail = text;
        followers.forEach(f -> f.walker.stop());
    }

    @Override
    public Map<String, Object> snapshot() {
        var out = new LinkedHashMap<String, Object>();
        Follower first = followers.isEmpty() ? null : followers.getFirst();
        out.put("stage", status.terminal() ? "ended" : first == null ? "waiting" : first.status);
        out.put("detail", detail);
        out.put("reason", reason);
        out.put("target", target.name());
        out.put("distance", distance);
        out.put("seen", target.seen());
        out.put("online", target.online());
        if (target.known()) {
            out.put("last_seen", JobPayload.cellList(target.cell()));
            out.put("last_seen_tick", target.seenTick());
        }
        if (target.elsewhere() != null) out.put("target_dimension", target.elsewhere());
        if (first != null) {
            out.put("gap", Walker.tenths(first.gap));
            out.put("last_walk_reason", first.reason);
        }
        long idle = followers.stream().mapToLong(f -> f.walker.idle()).max().orElse(0);
        out.put("idle_ticks", idle);
        out.put("stalled", idle >= Walker.STALL_TICKS);
        var bodies = new LinkedHashMap<String, Object>();
        for (Follower f : followers) {
            bodies.put(f.walker.body().id(), Map.of("status", f.status, "gap", Walker.tenths(f.gap), "reason", f.reason));
        }
        out.put("bodies", bodies);
        return out;
    }
}
