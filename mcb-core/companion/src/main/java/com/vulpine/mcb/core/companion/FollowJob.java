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
import com.vulpine.mcb.core.job.Ward;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Players;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Kind {@code follow}: {@code {player, distance?: 2..8 (4), hint?: [x, y, z]}}. Every body keeps within its distance of
 * the player until the job is cancelled: the first at {@code distance}, each further one a block more. Out of sight they
 * go where the player was last seen and wait there. A failed walk is tried again a second later, for as long as it takes.
 * Ends by itself only when the player was never seen ({@code not_seen}), went to another dimension and no body
 * found a portal there by the place they were last seen at ({@link Journey}; {@code target_left_dimension}), or no body is left ({@code no_bodies}).
 *
 * <p>Kind {@code guard}: {@code {target: {player} | {pos: [x, y, z]} | {place: name}, distance?, hint?}}. The same walk after a
 * player, or to a post and back to it whenever something drew the body off, with the player or post as the body's
 * {@link Ward}: the self-defence (GuardLayer) fights what comes near it, which a follower leaves alone. A place nobody
 * remembered makes it FAILED with {@code unknown_place}.
 */
public final class FollowJob implements Job {
    public static final String KIND = "follow";
    public static final String GUARD = "guard";

    /** Let out this much over the distance before walking again, so a body does not start for every step of the player. */
    private static final double SLACK = 1.0;
    private static final long RETRY_TICKS = 20;
    /** With no portal to go after the others by, this long until it looks for one again. */
    private static final long LOOK_AGAIN_TICKS = 200;

    /** One body: its walk, and what became of the last one. */
    private static final class Follower {
        final Walker walker;
        final Journey journey;
        long retryAt;
        String reason = "";
        String status = "waiting";
        /** Blocks to go as of its last tick; null before the first, since zero would read as being there. */
        Double gap;
        /** Nowhere to go any more on this body's account: at the last place seen, or unable to get there. */
        boolean rests;
        /** The guard has the body: no walk is driven for it. */
        boolean suspended;

        Follower(Walker walker, Journey journey) {
            this.walker = walker;
            this.journey = journey;
        }
    }

    private final String id;
    private final JobContext context;
    private final Gates gates;
    private final Players players;
    private final String kind;
    /** Null only while a named place is not looked up yet. */
    private Target target;
    private final String placeName;
    private final PlaceBook places;
    private final double distance;
    private final List<Follower> followers = new ArrayList<>();
    private JobStatus status = JobStatus.RUNNING;
    private String reason = "";
    private String detail;

    private FollowJob(String kind, JobRequest request, JobContext context, Players players, PlaceBook places, Gates gates) {
        this.id = request.id();
        this.kind = kind;
        this.context = context;
        this.gates = gates;
        this.players = players;
        this.places = places;
        var to = kind.equals(GUARD) ? JobPayload.object(request.payload().get("target"), "target")
            : Map.<String, Object>of("player", JobPayload.text(request.payload(), "player"));
        if (to.size() != 1 || !Set.of("player", "pos", "place").containsAll(to.keySet())) throw JobPayload.bad("target");
        this.placeName = to.containsKey("place") ? JobPayload.text(to, "place") : null;
        if (placeName != null && placeName.isBlank()) throw JobPayload.bad("target");
        if (to.containsKey("player")) {
            this.target = Target.read(request.payload(), JobPayload.text(to, "player"), players, context.dimension(), gates);
        } else if (to.containsKey("pos")) {
            Cell post = JobPayload.cell(to.get("pos"), "target");
            this.target = Target.post(post, context.dimension(), post.x() + " " + post.y() + " " + post.z());
        }
        Object asked = request.payload().get("distance");
        this.distance = asked == null ? 4 : JobPayload.whole(asked, "distance", 2, 8);
        this.detail = "looking for " + label();
    }

    public static JobFactory factory(Players players, Gates gates) {
        return (request, context) -> new FollowJob(KIND, request, context, players, null, gates);
    }

    public static JobFactory guards(Players players, PlaceBook places, Gates gates) {
        return (request, context) -> new FollowJob(GUARD, request, context, players, places, gates);
    }

    private String label() {
        return target == null ? placeName : target.name();
    }

    @Override
    public Optional<Ward> ward(String bodyId) {
        return kind.equals(GUARD) && target != null && target.known()
                && target.whereabouts().equals(where(bodyId))
            ? Optional.of(target.ward()) : Optional.empty();
    }

    private String where(String bodyId) {
        return players.body(bodyId).map(Players.Player::dimension).orElse(context.dimension());
    }

    @Override public String id() { return id; }
    @Override public String kind() { return kind; }
    @Override public JobStatus status() { return status; }

    @Override
    public void join(Body body) {
        WalkRules rules = Walker.rules(id, context, () -> where(body.id())).withPurpose(WalkPurpose.FOLLOW);
        Walker walker = new Walker(body, rules);
        followers.add(new Follower(walker, new Journey(walker, rules, gates, players)));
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
        end(JobStatus.CANCELLED, why, (kind.equals(GUARD) ? "stopped guarding " : "stopped following ") + label());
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
            end(JobStatus.FAILED, "no_bodies", "nobody is left to " + kind + " " + label());
            return;
        }
        if (target == null) {
            String first = followers.getFirst().walker.body().id();
            PlaceBook.Place place = places.findAnywhere(first, context.dimension(), placeName);
            if (place == null) {
                end(JobStatus.FAILED, "unknown_place", places.unknown(first, context.dimension(), placeName));
                return;
            }
            target = Target.post(place.cell(), place.dimension(), placeName);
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

    /** On its way to where the target is, through a portal; one that found none stays and rests. */
    private boolean abroad(Follower f, long tick) {
        boolean failed = !f.journey.reason().isEmpty();
        if (failed && tick >= f.retryAt && target.elsewhere() == null) f.journey.reset();
        boolean post = kind.equals(GUARD) && players.find(target.name()).isEmpty();
        if (!f.journey.tick(tick, target.whereabouts(), post ? target.cell() : null, post ? null : target.cell())) return false;
        f.gap = null;
        f.reason = f.journey.reason();
        f.rests = !f.reason.isEmpty();
        if (f.rests && !failed) f.retryAt = tick + LOOK_AGAIN_TICKS;
        f.status = f.rests ? "waiting" : "following";
        f.walker.clock(tick);
        return true;
    }

    private void step(Follower f, long tick, double keep) {
        if (abroad(f, tick)) return;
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
        if (f.gap == null) return f.rests ? f.journey.detail() : "after " + target.name() + f.journey.leg();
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
        out.put("target", label());
        out.put("distance", distance);
        if (target == null) return out;  // a place nobody knows
        out.put("seen", target.seen());
        out.put("online", target.online());
        if (target.known()) {
            out.put("last_seen", JobPayload.cellList(target.cell()));
            out.put("last_seen_tick", target.seenTick());
        }
        if (target.elsewhere() != null) out.put("target_dimension", target.elsewhere());
        if (first != null) {
            if (first.gap != null) out.put("gap", Walker.tenths(first.gap));
            out.put("last_walk_reason", first.reason);
        }
        long idle = followers.stream().mapToLong(f -> f.walker.idle()).max().orElse(0);
        out.put("idle_ticks", idle);
        out.put("stalled", idle >= Walker.STALL_TICKS);
        var bodies = new LinkedHashMap<String, Object>();
        for (Follower f : followers) {
            var body = new LinkedHashMap<String, Object>(Map.of("status", f.status, "reason", f.reason));
            if (f.gap != null) body.put("gap", Walker.tenths(f.gap));
            bodies.put(f.walker.body().id(), body);
        }
        out.put("bodies", bodies);
        return out;
    }
}
