package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.job.Chores;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldFeed;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A body with nothing to do looks into the chests of the farms near it now and then, as a player does, and empties one that is
 * filling up: into the chest that somebody had it emptied into before, else into its own bag while that has room. Nobody knows
 * what is in a chest without opening it, so how fast it fills is worked out from one look to the next.
 */
public final class FarmChores implements Chores {
    /** So far a body goes for it, and no farther up or down than a farm and a floor or two. */
    static final int RADIUS = 64;
    /** Percent of a chest's slots from which it is emptied. */
    static final int FULL = 75;
    /** The first look at a farm, and one after a look that told nothing. */
    static final long LOOK = 6_000;
    /** Bounds for the time between two looks. */
    static final long SOONEST = 2_400, LATEST = 24_000;
    /** A body takes what it is to keep only with this many slots free. */
    static final int ROOM = 18;

    private record Place(String dimension, Cell origin) {}

    private static final class Look {
        long next, last = -1;
        /** How full it was left at the last look. */
        int left;
        boolean taken;
    }

    private final DeviceBook book;
    private final Function<Body, WorldFeed> feeds;
    private final Function<Body, Supplier<ReachWorld>> blocks;
    private final Map<Place, Look> looks = new HashMap<>();

    /** {@code blocks}: the world as it is at the moment, for a body that flies. */
    public FarmChores(DeviceBook book, Function<Body, WorldFeed> feeds, Function<Body, Supplier<ReachWorld>> blocks) {
        this.book = book;
        this.feeds = feeds;
        this.blocks = blocks;
    }

    @Override
    public Optional<Chore> due(Body body, long tick) {
        if (body.creative()) return Optional.empty(); // it has everything
        WorldFeed feed = feeds.apply(body);
        Cell here = body.pose().cell();
        for (Standing farm : book.farms(feed.dimension(), here)) {
            Look look = looks.computeIfAbsent(new Place(feed.dimension(), farm.origin()), p -> {
                Look first = new Look();
                first.next = tick + LOOK;
                return first;
            });
            if (look.taken || tick < look.next || farm.origin().distanceSquared(here) > (long) RADIUS * RADIUS) continue;
            if (farm.device().controls().outputs().stream().anyMatch(part -> feed.world().state(farm.at(part)) == null)) continue; // not loaded
            Cell into = book.into(feed.dimension(), farm);
            if (into == null && body.inventory().freeSlots() < ROOM) continue;
            return Optional.of(new Round(body, farm, into, look, feed));
        }
        return Optional.empty();
    }

    /** There, a look, what there is to carry, and back to where the body stood. */
    private final class Round implements Chore {
        private final Body body;
        private final Standing farm;
        private final Look look;
        private final Cell home;
        private final RunDeviceJob job;
        private Action back;

        Round(Body body, Standing farm, Cell into, Look look, WorldFeed feed) {
            this.body = body;
            this.farm = farm;
            this.look = look;
            this.home = body.pose().cell();
            Map<String, Object> asked = new LinkedHashMap<>(farm.save());
            asked.put("do", "empty");
            asked.put("least", FULL);
            if (into != null) asked.put("into", List.of(into.x(), into.y(), into.z()));
            this.job = RunDeviceJob.read("chore", asked, feed.dimension(), feed.world(), book).flying(blocks.apply(body));
            job.join(body);
            look.taken = true;
        }

        @Override
        public Map<String, Object> about() {
            return Map.of("do", "empty", "device", farm.device().id(), "title", farm.device().title(), "origin", List.of(farm.origin().x(), farm.origin().y(), farm.origin().z()));
        }

        @Override
        public boolean tick(long tick) {
            if (back != null) return !back.status().terminal();
            job.tick(tick);
            if (!job.status().terminal()) return true;
            seen(tick);
            if (body.pose().cell().distanceSquared(home) <= 4) return false;
            back = body.goTo(Goal.near(home, 1), farm.rules());
            return true;
        }

        /** When to look again: when it should be full at the pace it has filled since the last time. */
        private void seen(long tick) {
            look.taken = false;
            int full = (Integer) job.snapshot().get("full"), left = moved().isEmpty() ? full : 0;
            long wait = LOOK;
            if (look.last >= 0 && full > look.left) wait = (FULL - left) * (tick - look.last) / (full - look.left);
            else if (look.last >= 0) wait = LATEST;
            look.next = tick + Math.clamp(wait, SOONEST, LATEST);
            look.last = tick;
            look.left = left;
        }

        private Map<?, ?> moved() {
            return (Map<?, ?>) job.snapshot().get("moved");
        }

        @Override
        public void cancel(String why) {
            if (back != null) {
                if (!back.status().terminal()) body.cancel();
                return;
            }
            job.cancel(why);
            look.taken = false; // the same round is begun again when the body has time
        }

        @Override
        public String outcome() {
            return moved().isEmpty() ? "" : String.valueOf(job.snapshot().get("detail"));
        }
    }
}
