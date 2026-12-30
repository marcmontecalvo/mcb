package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.DelegatingRoute;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Route;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Players;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Kind {@code goto}: {@code {target: {pos: [x, y, z], dimension?} | {player: name} | {place: name} | {dimension: id}, radius?: 0..32 (2), hint?: [x, y, z]}}. Every
 * body walks to within {@code radius} of the place, or of the player wherever they walk meanwhile (their last seen place
 * when they get out of sight); beside a player counts once they have stayed there {@link #SETTLE_TICKS}, so a player who
 * walks on is gone after. A named place is looked up in the {@link PlaceBook} for the first body, in the job's
 * dimension and then in the others, when the job first ticks; one that is nowhere makes it FAILED with
 * {@code unknown_place}. What is in another dimension is gone to through a nether portal ({@link Journey}); with only a
 * dimension to go to, being there is enough. It ends when every body has arrived or has no way there; the first that has none makes it
 * FAILED with the navigator's reason.
 */
public final class GotoJob implements Job {
    public static final String KIND = "goto";
    /** A player who stays beside the body this long has stopped where they were going. */
    static final long SETTLE_TICKS = 20;

    private static final class Traveller {
        final Walker walker;
        final Journey journey;
        String status = "walking";
        String reason = "", detail = "";
        /** Blocks to go as of its last tick; null before the first, since zero would read as being there. */
        Double gap;
        /** The tick the body got beside the goal, or the goal last moved while it was, -1 while it is not beside. */
        long reachedAt = -1;
        /** The goal as of the last tick, to see a player move a step while the body waits. */
        Cell lastGoal;
        /** It builds a portal of its own, as it knows none near enough; null when it does not. */
        PortalJob portal;
        boolean raised;
        /** What became of that, when it was not built. */
        Map<String, Object> unbuilt;
        /** The guard has the body: no walk is driven for it. */
        boolean suspended;

        Traveller(Walker walker, Journey journey) {
            this.walker = walker;
            this.journey = journey;
        }
    }

    /** With what a portal takes in its pack, a body builds one sooner than walk further than this to another. */
    private static final double WORTH_THE_WALK = 200;
    private final String id;
    private final JobContext context;
    private final Players players;
    private final Gates gates;
    /** One of {@code place}, {@code target} and {@code placeName} is set; a named place sets {@code place} once looked up. */
    private Cell place;
    private final String placeName;
    private final PlaceBook places;
    /** Where {@link #place} is, or the dimension that is the whole goal. */
    private String dimension;
    private final Target target;
    private final double radius;
    private final List<Traveller> travellers = new ArrayList<>();
    private JobStatus status = JobStatus.RUNNING;
    private String reason = "";
    private String detail;

    private GotoJob(JobRequest request, JobContext context, Players players, PlaceBook places, Gates gates) {
        this.id = request.id();
        this.context = context;
        this.players = players;
        this.gates = gates;
        var payload = request.payload();
        var to = JobPayload.object(payload.get("target"), "target");
        if ((to.containsKey("pos") ? 1 : 0) + (to.containsKey("player") ? 1 : 0) + (to.containsKey("place") ? 1 : 0) + (to.size() == 1 && to.containsKey("dimension") ? 1 : 0) != 1
            || to.containsKey("dimension") && to.size() > 1 && !to.containsKey("pos")) {
            throw JobPayload.bad("target");
        }
        this.places = places;
        this.dimension = to.containsKey("dimension") ? JobPayload.text(to, "dimension") : context.dimension();
        placeName = to.containsKey("place") ? JobPayload.text(to, "place") : null;
        if (placeName != null && placeName.isBlank()) throw JobPayload.bad("target");
        place = to.containsKey("pos") ? JobPayload.cell(to.get("pos"), "target") : null;
        target = to.containsKey("player") ? Target.read(payload, JobPayload.text(to, "player"), players, context.dimension(), gates) : null;
        Object asked = payload.get("radius");
        radius = asked == null ? 2 : JobPayload.number(asked, "radius", 0, Goal.Near.MAX_RADIUS);
        detail = "to " + label();
    }

    public static JobFactory factory(Players players, PlaceBook places, Gates gates) {
        return (request, context) -> new GotoJob(request, context, players, places, gates);
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }

    @Override
    public void join(Body body) {
        WalkRules rules = Walker.rules(id, context, () -> players.body(body.id()).map(Players.Player::dimension).orElse(context.dimension()))
            .withPurpose(WalkPurpose.GOTO);
        Walker walker = new Walker(body, rules);
        travellers.add(new Traveller(walker, new Journey(walker, rules, gates, players)));
    }

    @Override
    public void leave(String bodyId) {
        travellers.removeIf(t -> {
            boolean it = t.walker.body().id().equals(bodyId);
            if (it) {
                t.walker.stop();
                if (t.portal != null) t.portal.leave(bodyId);
            }
            return it;
        });
    }

    @Override
    public void cancel(String why) {
        end(JobStatus.CANCELLED, why, "stopped on the way to " + label());
    }

    /** The walk is forgotten (the hub cancels it); the body keeps its place in the job and its status. */
    @Override
    public void suspend(String bodyId, String reason) {
        for (Traveller t : travellers) {
            if (!t.walker.body().id().equals(bodyId)) continue;
            t.suspended = true;
            t.walker.forget();
            if (t.portal != null) t.portal.suspend(bodyId, reason);
        }
    }

    @Override
    public Optional<Route> route(String bodyId) {
        var own = new OwnRoute(this, bodyId);
        return Optional.of(new DelegatingRoute(() -> travellers.stream().filter(t -> t.portal != null && t.walker.body().id().equals(bodyId))
            .findFirst().<Route>flatMap(t -> t.portal.route(bodyId)).orElse(own)));
    }

    @Override
    public boolean feeds(String bodyId) {
        return travellers.stream().anyMatch(t -> t.portal != null && t.walker.body().id().equals(bodyId) && t.portal.feeds(bodyId));
    }

    /** The next tick walks it to the goal afresh, wherever the guard left it. */
    @Override
    public void resume(String bodyId) {
        for (Traveller t : travellers) {
            if (!t.walker.body().id().equals(bodyId)) continue;
            t.suspended = false;
            t.reachedAt = -1;
        }
    }

    @Override
    public void tick(long tick) {
        if (status.terminal()) return;
        if (travellers.isEmpty()) {
            end(JobStatus.FAILED, "no_bodies", "nobody is left to go to " + label());
            return;
        }
        if (placeName != null && place == null) {
            String first = travellers.getFirst().walker.body().id();
            PlaceBook.Place known = places.findAnywhere(first, context.dimension(), placeName);
            if (known == null) {
                end(JobStatus.FAILED, "unknown_place", places.unknown(first, context.dimension(), placeName));
                return;
            }
            place = known.cell();
            dimension = known.dimension();
        }
        if (target != null) {
            target.look(tick, travellers.stream().map(t -> t.walker.body()).toList());
            if (!target.known()) {
                end(JobStatus.FAILED, "not_seen", "I can't see " + target.name());
                return;
            }
        }
        for (Traveller t : travellers) if (!t.suspended && !abroad(t, tick)) step(t, tick);
        PortalJob raising = travellers.getFirst().portal;
        detail = "to " + label() + (raising != null ? ", " + raising.snapshot().get("detail") : travellers.getFirst().journey.leg());
        if (travellers.stream().anyMatch(t -> t.status.equals("walking"))) return;
        Traveller failed = travellers.stream().filter(t -> t.status.equals("failed")).findFirst().orElse(null);
        if (failed != null) {
            end(JobStatus.FAILED, failed.reason, "to " + label() + ": " + failed.reason
                + (failed.detail.isEmpty() ? "" : " (" + failed.detail + ")"));
        } else if (target != null && target.elsewhere() != null) {
            end(JobStatus.FAILED, "target_left_dimension", target.name() + " went to " + target.elsewhere());
        } else if (target != null && target.guessed()) {
            end(JobStatus.FAILED, "not_seen", "I can't see " + target.name());
        } else {
            end(JobStatus.DONE, "", "at " + label());
        }
    }

    /** On its way to the goal's dimension, or found no way there. */
    private boolean abroad(Traveller t, long tick) {
        if (t.status.equals("failed")) return false;
        String there = target != null ? target.whereabouts() : dimension;
        if (t.portal != null && raising(t, tick)) return true;
        boolean builds = target == null && !t.raised && gates.yard() != null && PortalJob.able(t.walker.body());
        t.journey.within(builds ? WORTH_THE_WALK : Double.MAX_VALUE);
        boolean abroad = t.journey.tick(tick, there, target == null ? place : target.in(there), target == null ? null : target.in(t.journey.here(context.dimension())));
        if (abroad) {
            t.status = "walking";
            t.reachedAt = -1;
            t.gap = null;
        }
        if (builds && t.journey.reason().equals("no_portal")) {
            t.raised = true;
            t.portal = new PortalJob(new JobRequest(id, PortalJob.KIND, Map.of()), context, players, places, gates);
            t.portal.join(t.walker.body());
            return true;
        }
        if (t.journey.reason().equals("no_portal") && t.unbuilt != null) {
            t.status = "failed";
            t.reason = String.valueOf(t.unbuilt.get("reason"));
            t.detail = String.valueOf(t.unbuilt.get("detail"));
            return true;
        }
        if (!t.journey.reason().isEmpty()) {
            t.status = "failed";
            // Somebody who went where it cannot follow: that they are gone is what there is to say.
            boolean lost = target != null && t.journey.reason().startsWith("no_");
            t.reason = lost ? "target_left_dimension" : t.journey.reason();
            t.detail = t.journey.detail();
        }
        t.walker.clock(tick);
        return abroad;
    }

    /** Still at its own portal; once that is lit the way goes through it. */
    private boolean raising(Traveller t, long tick) {
        PortalJob portal = t.portal;
        portal.tick(tick);
        if (!portal.status().terminal()) return true;
        t.portal = null;
        t.journey.reset();
        // it could not: then by one it knows, however far, and where there is none this is why
        if (portal.status() != JobStatus.DONE) t.unbuilt = portal.snapshot();
        return false;
    }

    private void step(Traveller t, long tick) {
        Walker walker = t.walker;
        // The dimension is all there was to reach, or all that is known of where they are.
        if (goal() == null || target != null && target.guessed()) {
            t.status = "arrived";
            return;
        }
        Goal.Near goal = Goal.near(goal(), radius);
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
            } else if (!goal.centre().equals(t.lastGoal) && t.lastGoal != null) {
                // Still on the move, if only a step: stopped means stood still for the whole wait.
                t.reachedAt = tick;
            } else if (tick - t.reachedAt >= settle()) t.status = "arrived";
        }
        t.lastGoal = goal.centre();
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
        return place != null ? place : target != null ? target.cell() : null;
    }

    private String label() {
        return placeName != null ? placeName : place == null && target == null ? Journey.named(dimension) : place != null ? place.x() + " " + place.y() + " " + place.z() : target.name();
    }

    private void end(JobStatus to, String why, String text) {
        if (status.terminal()) return;
        status = to;
        reason = why;
        detail = text;
        travellers.forEach(t -> {
            t.walker.stop();
            if (t.portal != null) t.portal.cancel(why);
        });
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
        if (!travellers.isEmpty() && travellers.getFirst().gap != null) out.put("gap", Walker.tenths(travellers.getFirst().gap));
        long idle = travellers.stream().mapToLong(t -> t.walker.idle()).max().orElse(0);
        out.put("idle_ticks", idle);
        out.put("stalled", idle >= Walker.STALL_TICKS);
        var bodies = new LinkedHashMap<String, Object>();
        for (Traveller t : travellers) {
            var body = new LinkedHashMap<String, Object>(Map.of("status", t.status, "reason", t.reason,
                "end_pose", Walker.at(t.walker.body().pose())));
            if (t.gap != null) body.put("gap", Walker.tenths(t.gap));
            bodies.put(t.walker.body().id(), body);
        }
        out.put("bodies", bodies);
        return out;
    }
}
