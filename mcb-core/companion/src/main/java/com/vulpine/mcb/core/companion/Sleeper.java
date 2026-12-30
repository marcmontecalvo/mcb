package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.combat.Burrow;
import com.vulpine.mcb.core.combat.Profiles;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.Urgency;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Nights in a bed, as a player spends them: a body with nothing to do goes to bed when it is dark, and one at work joins
 * when a person sleeps, so that the night is skipped for everybody. The bed is the nearest free one within
 * {@link #RADIUS}, else one the body carries, put down beside it and picked up again in the morning. The guard runs this
 * ({@link GuardLayer#nights}) for a body it has nothing to defend from, and gets it up when it has ({@link #wake}).
 */
public final class Sleeper {
    static final int RADIUS = 32, HEIGHT = 8;
    /** A body in no job goes to bed once it has had nothing to do this long. */
    static final long IDLE_TICKS = 100;
    /** Between two looks for a reason to sleep. */
    static final long LOOK_TICKS = 20;
    /** No bed, or one that could not be slept in: looked at again this much later. */
    static final long RETRY_TICKS = 600;
    /** The game lets nobody sleep with a monster this near the bed, sideways and up or down. */
    static final double MONSTER_SIDE = 8, MONSTER_HEIGHT = 5;
    /** A broken bed is looked for this far off and this long. */
    static final double COLLECT_RADIUS = 8;
    static final long COLLECT_TICKS = 200;
    private static final int SCAN_LIMIT = 16;
    private static final String M = "minecraft:";
    /** Slept in once: it is gone when its sleeper gets up. */
    private static final String STRAW = M + "straw_bed";
    private static final Set<String> BEDS = Stream.of("straw", "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
        "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black").map(c -> M + c + "_bed")
        .collect(Collectors.toUnmodifiableSet());
    private static final Map<String, int[]> FACINGS = new LinkedHashMap<>();

    static {
        FACINGS.put("east", new int[]{1, 0});
        FACINGS.put("west", new int[]{-1, 0});
        FACINGS.put("south", new int[]{0, 1});
        FACINGS.put("north", new int[]{0, -1});
    }

    /** What the world says of the night. */
    public interface Nights {
        /** The game would let the body sleep now: dark, or a thunderstorm. */
        boolean bedtime(Body body);

        /** A person (not a bot) in the body's world is in bed. */
        boolean personSleeps(Body body);
    }

    private enum Stage { GO, PLACE, LIE, FETCH, PICK_UP, COLLECT }

    /** A bed to sleep in: its two halves, and the item it was put down from (null: it stands there already). */
    private record Bed(Cell foot, Cell head, String facing, String item) {
        /** To be picked up once slept in. */
        boolean packed() { return item != null && !item.equals(STRAW); }
    }

    private static final class State {
        Body body;
        /** Null while the body is not the sleeper's. */
        Stage stage;
        Action pending;
        Bed bed;
        String job;
        /** Why it got up, told once a bed it put down is picked up. */
        String end;
        /** A bed put down and left standing for a fight. */
        Bed left;
        long idleSince = -1;
        long lookAt;
        long collectBy;
        /** The stop it sleeps in. */
        StopTicket stop;
        /** Beds like it already in the bag as it is broken. */
        int had;
        /** Told to stop: up until the next night. */
        boolean up;
    }

    /** A night is long: its job gives back what only this body held. */
    private static final long NIGHT_TICKS = 12_000;

    private final JobHub hub;
    private final Function<Body, WorldFeed> feeds;
    private final Burrow.Knowledge knowledge;
    private final Nights nights;
    private final GuardLayer.Events events;
    private final Map<String, State> states = new HashMap<>();

    Sleeper(JobHub hub, Function<Body, WorldFeed> feeds, Burrow.Knowledge knowledge, Nights nights, GuardLayer.Events events) {
        this.hub = Objects.requireNonNull(hub, "hub");
        this.feeds = Objects.requireNonNull(feeds, "feeds");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.nights = Objects.requireNonNull(nights, "nights");
        this.events = Objects.requireNonNull(events, "events");
    }

    /** One tick of a body with nothing to fear. */
    void tick(Body body, long tick) {
        State s = states.computeIfAbsent(body.id(), id -> new State());
        if (s.body != body) {
            gone(body.id());
            State fresh = new State();
            fresh.body = body;
            states.put(body.id(), fresh);
            s = fresh;
        }
        if (!busy(s)) consider(body, s, tick); // else the stop it sleeps in goes on by itself
    }

    /** Its job fights for it, or the operator says so: up at once, its job its own again. */
    void wake(String bodyId, String why) {
        State s = states.get(bodyId);
        if (s == null) return;
        s.idleSince = -1;
        rouse(bodyId, s, why);
        if (busy(s)) s.stop.cancel();
    }

    private void rouse(String bodyId, State s, String why) {
        if (s.stage == null) return;
        if (!s.pending.status().terminal()) s.body.cancel();
        if (s.bed.packed() && s.stage != Stage.PLACE) s.left = s.bed;
        release(bodyId, s, why);
    }

    /** The operator's stop: up, and up for the rest of the night. */
    void stop(String bodyId) {
        State s = states.get(bodyId);
        if (s == null || !busy(s)) return;
        wake(bodyId, "stopped");
        s.up = true;
    }

    /** The body is no longer there. */
    void gone(String bodyId) {
        State s = states.remove(bodyId);
        if (s == null) return;
        if (s.stage != null) release(bodyId, s, "died");
        if (busy(s)) s.stop.cancel();
    }

    /** It sleeps, or is on its way to bed or packing one up. */
    boolean holds(String bodyId) {
        State s = states.get(bodyId);
        return s != null && busy(s);
    }

    private static boolean busy(State s) {
        return s.stop != null && !s.stop.state().terminal();
    }

    /** What it does from the tick the stop has the body until it is up again. */
    private Turn night(Body body, State s, long now) {
        return new Turn(now) {
            @Override
            boolean goesOn(long tick) {
                go(body, s, tick);
                return s.stage != null;
            }

            @Override
            void dropped(String why) {
                if (s.stage == null) return;
                s.idleSince = -1;
                if (gone(why)) release(body.id(), s, "died");
                else rouse(body.id(), s, "threat");
            }
        };
    }

    // --- whether and where -----------------------------------------------------------------

    private void consider(Body body, State s, long tick) {
        Optional<String> job = hub.jobOf(body.id());
        if (job.isPresent() || body.busy()) s.idleSince = -1;
        else if (s.idleSince < 0) s.idleSince = tick;
        if (s.left != null) {
            Bed bed = s.left;
            s.left = null;
            take(body, s, bed, job.orElse(null), () -> {
                s.end = "bed_fetched";
                Goal.Near beside = Goal.near(bed.foot(), 2);
                if (beside.contains(feet(body))) {
                    pickUp(body, s);
                } else { // a fight ends anywhere
                    s.pending = body.goTo(beside, rules(feeds.apply(body)));
                    s.stage = Stage.FETCH;
                }
            });
            return;
        }
        if (!nights.bedtime(body)) {
            s.up = false;
            s.lookAt = 0;
            return;
        }
        if (tick < s.lookAt) return;
        if (s.up || (job.isPresent() ? !nights.personSleeps(body) : s.idleSince < 0 || tick - s.idleSince < IDLE_TICKS)) return;
        s.lookAt = tick + LOOK_TICKS;
        WorldFeed feed = feeds.apply(body);
        if (!feed.dimension().equals(M + "overworld")) return; // a bed blows up anywhere else
        Bed there = standing(body, feed);
        Bed bed = there != null ? there : carried(body, feed);
        if (bed == null || monstersNear(feed, bed.head())) {
            s.lookAt = tick + RETRY_TICKS;
            return;
        }
        s.lookAt = tick + RETRY_TICKS;
        take(body, s, bed, job.orElse(null), () -> {
            s.end = null;
            events.emit(body.id(), "sleep", data(s, "at", List.of(bed.head().x(), bed.head().y(), bed.head().z())));
            if (bed.item() == null) {
                s.pending = body.goTo(Goal.near(bed.head(), 2), rules(feed));
                s.stage = Stage.GO;
            } else {
                s.pending = body.placeBlock(bed.foot(), bed.item() + "[facing=" + bed.facing() + ",part=foot]");
                s.stage = Stage.PLACE;
            }
        });
    }

    /** Asks for the body; {@code first} is the first thing it does once the stop has it. */
    private void take(Body body, State s, Bed bed, String job, Runnable first) {
        s.bed = bed;
        s.job = job;
        s.stop = hub.agendas().attach(body).post(new StopRequest("sleep", "guard", "guard", Urgency.NOW, StopRequest.NO_DEADLINE,
            NIGHT_TICKS, (sleeper, now) -> {
                first.run();
                return night(body, s, now);
            }));
    }

    /** The nearest bed nobody is in or on the way to. */
    private Bed standing(Body body, WorldFeed feed) {
        WorldView world = feed.world();
        for (WorldScan.Found f : feed.scan().find(new WorldScan.Query(BEDS, feet(body), RADIUS, HEIGHT, HEIGHT, SCAN_LIMIT))) {
            Map<String, String> state = BlockState.parse(world.state(f.cell())).properties();
            int[] d = FACINGS.get(state.get("facing"));
            if (d == null || "true".equals(state.get("occupied"))) continue;
            boolean head = "head".equals(state.get("part"));
            Cell foot = head ? f.cell().offset(-d[0], 0, -d[1]) : f.cell();
            Bed bed = new Bed(foot, foot.offset(d[0], 0, d[1]), state.get("facing"), null);
            if (states.values().stream().noneMatch(o -> busy(o) && o.bed.head().equals(bed.head()))) return bed;
        }
        return null;
    }

    /** Where a carried bed goes: from the cell beside the body away from it, on solid ground, with air over it. */
    private Bed carried(Body body, WorldFeed feed) {
        String item = BEDS.stream().filter(b -> body.inventory().count(b) > 0)
            .min(Comparator.comparing((String b) -> b.equals(STRAW)).thenComparing(Comparator.naturalOrder())).orElse(null);
        if (item == null || !body.pose().onGround()) return null;
        Pose at = body.pose();
        List<Entity> near = feed.entities().near(at.x(), at.y(), at.z(), 4);
        for (Map.Entry<String, int[]> f : FACINGS.entrySet()) {
            int[] d = f.getValue();
            Cell foot = feet(body).offset(d[0], 0, d[1]), head = foot.offset(d[0], 0, d[1]);
            if (touches(at.x(), at.z(), 0.6, foot) || near.stream().anyMatch(e -> Math.abs(e.y() - foot.y()) < 1
                && (touches(e.x(), e.z(), e.width(), foot) || touches(e.x(), e.z(), e.width(), head)))) continue;
            if (free(feed, foot) && free(feed, head)) return new Bed(foot, head, f.getKey(), item);
        }
        return null;
    }

    /** Something this wide standing there reaches into the cell: the game puts no bed on it. */
    private static boolean touches(double x, double z, double width, Cell c) {
        double reach = 0.5 + width / 2;
        return Math.abs(x - c.x() - 0.5) < reach && Math.abs(z - c.z() - 0.5) < reach;
    }

    private boolean free(WorldFeed feed, Cell c) {
        String under = feed.world().state(c.offset(0, -1, 0));
        return Burrow.OPEN.contains(feed.world().state(c)) && Burrow.OPEN.contains(feed.world().state(c.offset(0, 1, 0)))
            && under != null && !knowledge.shapes().collision(under).isEmpty()
            && !hub.ownedByOther("", feed.dimension(), c);
    }

    private static boolean monstersNear(WorldFeed feed, Cell head) {
        double x = head.x() + 0.5, z = head.z() + 0.5;
        for (Entity e : feed.entities().near(x, head.y(), z, MONSTER_SIDE * 2)) {
            if (Profiles.HOSTILE.contains(e.type()) && Math.abs(e.x() - x) <= MONSTER_SIDE && Math.abs(e.z() - z) <= MONSTER_SIDE
                && Math.abs(e.y() - head.y()) <= MONSTER_HEIGHT) return true;
        }
        return false;
    }

    // --- the night -------------------------------------------------------------------------

    private void go(Body body, State s, long tick) {
        if (!Objects.equals(hub.jobOf(body.id()).orElse(null), s.job)) {
            rouse(body.id(), s, "new_order");
            return;
        }
        boolean settled = s.pending.status().terminal();
        if (!settled && s.job != null && s.stage != Stage.FETCH && s.stage != Stage.PICK_UP && s.stage != Stage.COLLECT
            && !nights.personSleeps(body) && nights.bedtime(body)) {
            body.cancel();
            up(body, s, "person_up");
            return;
        }
        if (s.stage == Stage.COLLECT) {
            collect(body, s, tick);
            return;
        }
        if (!settled) return;
        boolean ok = s.pending.status() == Action.Status.DONE;
        switch (s.stage) {
            case GO, PLACE -> {
                if (!ok) {
                    release(body.id(), s, s.pending.reason());
                    return;
                }
                s.pending = body.sleep(s.bed.head());
                s.stage = Stage.LIE;
            }
            case LIE -> up(body, s, ok ? "morning" : s.pending.reason());
            case FETCH -> {
                if (ok) pickUp(body, s);
                else release(body.id(), s, "bed_lost");
            }
            case PICK_UP -> {
                if (!ok) {
                    release(body.id(), s, "bed_lost");
                    return;
                }
                s.stage = Stage.COLLECT;
                s.collectBy = tick + COLLECT_TICKS;
                collect(body, s, tick);
            }
            case COLLECT -> throw new IllegalStateException("collected above");
        }
    }

    /** Onto the bed lying there, and staying until it is in the bag: the game hands an item over a moment after it fell. */
    private void collect(Body body, State s, long tick) {
        boolean walking = !s.pending.status().terminal();
        if (body.inventory().count(s.bed.item()) > s.had) {
            if (walking) body.cancel();
            release(body.id(), s, s.end);
            return;
        }
        if (walking) return;
        if (tick >= s.collectBy) {
            release(body.id(), s, "bed_lost");
            return;
        }
        WorldFeed feed = feeds.apply(body);
        for (Drop d : feed.drops().near(s.bed.foot(), COLLECT_RADIUS)) {
            if (!d.item().equals(s.bed.item())) continue;
            Goal.Near onto = Goal.near(new Cell((int) Math.floor(d.x()), (int) Math.floor(d.y() + 1e-6), (int) Math.floor(d.z())), 0);
            if (!onto.contains(feet(body))) s.pending = body.goTo(onto, rules(feed));
            return;
        }
    }

    /** Out of bed: one it put down is packed up first. */
    private void up(Body body, State s, String end) {
        s.end = end;
        if (!s.bed.packed() || s.stage == Stage.PLACE) release(body.id(), s, end);
        else pickUp(body, s);
    }

    private static void pickUp(Body body, State s) {
        s.had = body.inventory().count(s.bed.item());
        s.pending = body.breakBlock(s.bed.foot());
        s.stage = Stage.PICK_UP;
    }

    private void release(String id, State s, String end) {
        events.emit(id, "sleep_end", data(s, "end", end));
        s.stage = null;
        s.pending = null;
        s.idleSince = -1;
    }

    private static Map<String, Object> data(State s, String key, Object value) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(key, value);
        out.put("carried", s.bed.item() != null);
        out.put("job", s.job);
        return out;
    }

    private WalkRules rules(WorldFeed feed) {
        return WalkRules.OPEN.withPurpose(WalkPurpose.SLEEP).withOthers(cell -> hub.ownedByOther("", feed.dimension(), cell));
    }

    private static Cell feet(Body body) {
        Pose p = body.pose();
        return new Cell((int) Math.floor(p.x()), (int) Math.floor(p.y() + 1e-6), (int) Math.floor(p.z()));
    }
}
