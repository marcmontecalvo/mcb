package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Route;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Players;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Kind {@code give}: {@code {player, item, count?, hint?: [x, y, z]}}; one body. It walks to the player ({@link GotoJob}, so also
 * after one who walks on, and through a portal) and throws them so many of the item, or of a group's ({@code #minecraft:logs}) whatever
 * it carries; all it has without a count, and what it has when that is less. With none it does not set out ({@code nothing_to_give}).
 * Else FAILED with the walk's reason or the throw's.
 */
public final class GiveJob implements Job {
    public static final String KIND = "give";
    /** Throws land two to four blocks away: from here that is about where the player stands. */
    private static final double BESIDE = 3;
    /** Further away than this the player has walked on. */
    private static final double IN_REACH = 5;

    private final JobRequest request;
    private final JobContext context;
    private final Players players;
    private final PlaceBook places;
    private final Gates gates;
    private final Function<String, List<String>> groups;
    private final String player, item;
    private final int count;
    private Body body;
    private Job walk;
    private Action toss;
    private boolean suspended;
    private Map<String, Integer> given = Map.of();
    private JobStatus status = JobStatus.RUNNING;
    private String reason = "", detail;

    private GiveJob(JobRequest request, JobContext context, Players players, PlaceBook places, Gates gates, Function<String, List<String>> groups) {
        this.request = request;
        this.context = context;
        this.players = players;
        this.places = places;
        this.gates = gates;
        this.groups = groups;
        var payload = request.payload();
        player = JobPayload.text(payload, "player");
        item = JobPayload.text(payload, "item");
        count = payload.get("count") == null ? Integer.MAX_VALUE : JobPayload.whole(payload.get("count"), "count", 1, Integer.MAX_VALUE);
        detail = "to " + player;
        walk = walk();
    }

    /** {@code groups}: the items of an item tag. */
    public static JobFactory factory(Players players, PlaceBook places, Gates gates, Function<String, List<String>> groups) {
        return (request, context) -> new GiveJob(request, context, players, places, gates, groups);
    }

    private Job walk() {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("target", Map.of("player", player));
        payload.put("radius", BESIDE);
        if (request.payload().get("hint") != null) payload.put("hint", request.payload().get("hint"));
        return GotoJob.factory(players, places, gates).create(new JobRequest(request.id(), GotoJob.KIND, payload), context);
    }

    @Override public String id() { return request.id(); }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }

    @Override
    public void join(Body body) {
        if (this.body != null) throw new IllegalStateException("one_body: " + KIND);
        this.body = body;
        walk.join(body);
    }

    @Override
    public void leave(String bodyId) {
        walk.leave(bodyId);
        if (body != null && body.id().equals(bodyId)) body = null;
    }

    @Override
    public Optional<Route> route(String bodyId) { return Optional.of(new OwnRoute(this, bodyId)); }

    @Override
    public void suspend(String bodyId, String stop) {
        suspended = true;
        toss = null;
        walk.suspend(bodyId, stop);
    }

    /** It may have been drawn off: to the player again. */
    @Override
    public void resume(String bodyId) {
        suspended = false;
        again();
    }

    private void again() {
        walk = walk();
        walk.join(body);
    }

    @Override
    public void tick(long tick) {
        if (status.terminal() || suspended) return;
        if (body == null) {
            end(JobStatus.FAILED, "no_bodies", "nobody is left to give " + player + " anything");
            return;
        }
        if (toss != null) {
            thrown();
            return;
        }
        var share = share();
        if (share.isEmpty()) {
            end(JobStatus.FAILED, "nothing_to_give", "I have none of that");
            return;
        }
        if (!walk.status().terminal()) walk.tick(tick);
        detail = String.valueOf(walk.snapshot().get("detail"));
        if (walk.status() == JobStatus.FAILED) end(JobStatus.FAILED, String.valueOf(walk.snapshot().get("reason")), detail);
        if (walk.status() != JobStatus.DONE || body.busy()) return;
        var to = players.find(player).orElse(null);
        var at = body.pose();
        if (to == null || to.distanceTo(at.x(), at.y(), at.z()) > IN_REACH) {
            again();
            return;
        }
        given = share;
        toss = body.drop(share, aim(at.cell(), to.cell()));
    }

    /**
     * Level at the player. From below, over their head at a spot as far behind them again: thrown level it came down short of the
     * edge they stood on, in the hole the bot had dug for them (2 of 6, December 30).
     */
    private static Cell aim(Cell from, Cell to) {
        int rise = to.y() - from.y();
        return rise <= 0 ? new Cell(to.x(), from.y() + 1, to.z()) : new Cell(2 * to.x() - from.x(), to.y() + 1, 2 * to.z() - from.z());
    }

    private void thrown() {
        if (toss.status() == Action.Status.RUNNING) return;
        if (toss.status() == Action.Status.DONE) {
            end(JobStatus.DONE, "", "to " + player);
        } else {
            given = Map.of();
            end(JobStatus.FAILED, toss.reason(), "I could not throw it to " + player);
        }
    }

    /** What there is to give now. */
    private Map<String, Integer> share() {
        var out = new TreeMap<String, Integer>();
        int left = count;
        for (String id : item.startsWith("#") ? groups.apply(item) : List.of(item)) {
            int part = Math.min(left, body.inventory().count(id));
            if (part > 0) out.put(id, part);
            left -= part;
        }
        return out;
    }

    @Override
    public void cancel(String why) { end(JobStatus.CANCELLED, why, "stopped on the way to " + player); }

    private void end(JobStatus to, String why, String text) {
        if (status.terminal()) return;
        status = to;
        reason = why;
        detail = text;
        if (!walk.status().terminal()) walk.cancel(why);
        if (toss != null && toss.status() == Action.Status.RUNNING) body.cancel();
    }

    @Override
    public Map<String, Object> snapshot() {
        var out = new LinkedHashMap<String, Object>(walk.snapshot());
        out.put("stage", status.terminal() ? "ended" : toss != null ? "giving" : "walking");
        out.put("detail", detail);
        out.put("reason", reason);
        out.put("given", given);
        return out;
    }
}
