package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Puts something in and looks where it comes out: each item in its own chests, or smelted, or just at the other end. What is in the
 * chests already does not count, and what was put in is taken out again where it can be.
 */
final class ItemsProof extends SwitchProof {
    /**
     * Something to put in.
     *
     * @param into the block, or the water that takes it along
     * @param thrown it is thrown into the water
     * @param spare  only when there is nothing in it yet
     */
    record Feed(Cell into, boolean thrown, Map<String, Integer> items, boolean spare) {}

    /**
     * What has to have come.
     *
     * @param places it may be in any of them
     * @param where  the same in words
     */
    record Wanted(String item, int count, Collection<Cell> places, String where) {}

    /** What has to stay where it is: a filter that lets go of its item sorts nothing any more. */
    record Kept(Cell place, String item) {}

    /** With so many of its item, and place holders in its other slots, a filter hopper opens its lock. */
    private static final int FULL = 41;
    /** How often it is looked for, each time after as long a wait. */
    private static final int LOOKS = 4;

    private final Deque<Feed> feeds;
    private final List<Wanted> wanted;
    private final List<Kept> kept;
    private final int patience;
    private final String good;
    private final Map<Cell, Map<String, Integer>> had = new LinkedHashMap<>(), has = new HashMap<>();
    /** Where nobody got to: what is there nobody knows. */
    private final Map<Cell, String> hidden = new LinkedHashMap<>();
    private int looks;

    /**
     * @param switches the levers it runs by, thrown while it is tried; none when it runs by itself
     * @param patience ticks until everything should have come
     * @param good     what to say when it works
     */
    ItemsProof(WorldView world, List<Cell> switches, List<Feed> feeds, List<Wanted> wanted, List<Kept> kept, int patience, String good) {
        super(world, switches, List.of());
        this.feeds = new ArrayDeque<>(feeds);
        this.wanted = List.copyOf(wanted);
        this.kept = List.copyOf(kept);
        this.patience = patience;
        this.good = good;
    }

    private Set<Cell> places() {
        Set<Cell> out = new LinkedHashSet<>();
        wanted.forEach(w -> out.addAll(w.places));
        kept.forEach(k -> out.add(k.place));
        return out;
    }

    @Override
    protected void begin() {
        look(new ArrayDeque<>(places()), had, () -> throwAll(new ArrayDeque<>(switches), this::feed));
    }

    private void look(Deque<Cell> places, Map<Cell, Map<String, Integer>> into, Runnable then) {
        if (places.isEmpty()) {
            then.run();
            return;
        }
        Cell c = places.poll();
        if (hidden.containsKey(c)) { // nobody got to it the first time
            look(places, into, then);
            return;
        }
        looking = () -> look(places, into, then);
        ask(Act.LOOK, c, Map.of(), inside -> {
            into.put(c, count(inside));
            look(places, into, then);
        });
    }

    /** Goes on with the next place when nobody gets to one. */
    private Runnable looking;

    @Override
    protected void missed(Turn was, String why) {
        if (was.act() == Act.LOOK && looking != null) {
            // what is not there holds nothing: that much is plain to see
            String is = world.state(was.cell());
            if (is == null || Drawing.holds(is)) hidden.put(was.cell(), why);
            looking.run();
        } else if (was.act() == Act.THROW) {
            // the water is closed in: straight into the hopper under it
            ask(Act.PUT, was.cell().offset(0, -1, 0), was.items(), inside -> feed());
        } else if (was.act() == Act.TAKE) cleared();
        else super.missed(was, why);
    }

    private void throwAll(Deque<Cell> levers, Runnable then) {
        if (levers.isEmpty()) then.run();
        else use(levers.poll(), () -> throwAll(levers, then));
    }

    private void feed() {
        Feed feed = feeds.poll();
        if (feed == null) {
            watch(patience, () -> false, this::check);
            return;
        }
        if (!feed.spare) {
            ask(feed.thrown ? Act.THROW : Act.PUT, feed.into, feed.items, inside -> feed());
            return;
        }
        looking = this::feed;
        ask(Act.LOOK, feed.into, Map.of(), inside -> {
            if (!inside.isEmpty()) feed();
            else ask(Act.PUT, feed.into, feed.items, now -> feed());
        });
    }

    /** Looks whether it has come. */
    private void check() {
        has.clear();
        look(new ArrayDeque<>(places()), has, () -> {
            List<String> missing = new ArrayList<>();
            for (Wanted w : wanted) {
                int came = came(w.item, w.places);
                if (came >= w.count) continue;
                missing.add(came + " of " + w.count + " " + said(w.item) + " came into " + w.where);
            }
            for (Kept k : kept) {
                int was = had.getOrDefault(k.place, Map.of()).getOrDefault(k.item, 0), is = was + gain(k.place, k.item);
                if (is * 2 >= was || hidden.containsKey(k.place)) continue;
                clear(gains(), () -> end(Verdict.FAILS, "the hopper at " + k.place.text() + " does not hold on to its " + said(k.item) + ": " + is + " of " + was + " are left"));
                return;
            }
            if (missing.isEmpty()) {
                clear(gains(), () -> end(Verdict.WORKS, good));
            } else if (++looks < LOOKS) {
                watch(patience, () -> false, this::check);
            } else {
                boolean blind = wanted.stream().anyMatch(w -> w.places.stream().anyMatch(hidden::containsKey));
                String saw = String.join("; ", missing) + (blind ? "; nobody could look into " + String.join(" and ", hidden.keySet().stream().map(Cell::text).toList()) : "");
                clear(gains(), () -> end(blind ? Verdict.UNSURE : Verdict.FAILS, saw));
            }
        });
    }

    private int came(String item, Collection<Cell> places) {
        int n = 0;
        for (Cell c : places) if (!full(c, item)) n += gain(c, item);
        return n;
    }

    /** A filter that is not full yet keeps what it gets; one that is has to pass it on. */
    private boolean full(Cell c, String item) {
        return kept.stream().anyMatch(k -> k.place.equals(c) && k.item.equals(item)) && had.getOrDefault(c, Map.of()).getOrDefault(item, 0) >= FULL;
    }

    private int gain(Cell c, String item) {
        return has.getOrDefault(c, Map.of()).getOrDefault(item, 0) - had.getOrDefault(c, Map.of()).getOrDefault(item, 0);
    }

    /** What came into chests. What a hopper holds on to is part of the machine now. */
    private Deque<Map.Entry<Cell, Map<String, Integer>>> gains() {
        Deque<Map.Entry<Cell, Map<String, Integer>>> out = new ArrayDeque<>();
        for (Cell c : places()) {
            if (!Set.of("chest", "trapped_chest", "barrel").contains(Drawing.bare(String.valueOf(world.state(c))))) continue;
            Map<String, Integer> more = new LinkedHashMap<>();
            for (Wanted w : wanted) if (w.places.contains(c) && gain(c, w.item) > 0) more.put(w.item, gain(c, w.item));
            if (!more.isEmpty()) out.add(Map.entry(c, more));
        }
        return out;
    }

    private Deque<Map.Entry<Cell, Map<String, Integer>>> left;
    private Runnable after;

    /** Takes that out again, and sets the levers back. */
    private void clear(Deque<Map.Entry<Cell, Map<String, Integer>>> gains, Runnable then) {
        left = gains;
        after = () -> throwAll(new ArrayDeque<>(switches), then);
        cleared();
    }

    private void cleared() {
        var one = left.poll();
        if (one == null) after.run();
        else ask(Act.TAKE, one.getKey(), one.getValue(), inside -> cleared());
    }
}
