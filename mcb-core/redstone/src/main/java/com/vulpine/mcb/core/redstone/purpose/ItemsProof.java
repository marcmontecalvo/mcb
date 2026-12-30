package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.world.BlockState;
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
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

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
     * @param rest   ticks until the next thing goes in
     */
    record Feed(Cell into, boolean thrown, Map<String, Integer> items, boolean spare, int rest) {
        Feed(Cell into, boolean thrown, Map<String, Integer> items, boolean spare) {
            this(into, thrown, items, spare, 0);
        }
    }

    /**
     * What has to have come.
     *
     * @param item   in words
     * @param is     whether an item is what is wanted
     * @param places it may be in any of them
     * @param where  the same in words
     */
    record Wanted(String item, Predicate<String> is, int count, Collection<Cell> places, String where) {
        Wanted(String item, int count, Collection<Cell> places, String where) {
            this(Boxes.said(item), item::equals, count, places, where);
        }
    }

    /**
     * What has to stay where it is: a filter that lets go of its item sorts nothing any more.
     *
     * @param stack  how many of the item are a full stack
     * @param beyond where it comes once the filter opens; empty when that is not looked at
     * @param feed   how it gets there; null when that is not looked at
     */
    record Kept(Cell place, String item, int stack, Collection<Cell> beyond, Feed feed) {
        Kept(Cell place, String item) {
            this(place, item, STACK, List.of(), null);
        }

        /** With so many of its item, and place holders in its other slots, a filter hopper opens its lock. */
        int opens() {
            return (FULL * stack + STACK - 1) / STACK;
        }
    }

    private static final int STACK = 64, FULL = 41;
    /** How often it is looked for, each time after as long a wait. */
    private static final int LOOKS = 4;
    /** Blocks within which a box comes to lie. */
    private static final int FAR = 8;

    private final Deque<Feed> feeds;
    private final List<Wanted> wanted;
    private final List<Kept> kept;
    private final int patience;
    private final String good;
    private final Map<Cell, Map<String, Integer>> had = new LinkedHashMap<>(), has = new HashMap<>();
    /** Where nobody got to: what is there nobody knows. */
    private final Map<Cell, String> hidden = new LinkedHashMap<>();
    private int looks;
    private boolean holds;
    /** The levers that were on already. */
    private final Set<Cell> found = new LinkedHashSet<>();
    private List<Cell> starts = List.of();
    private Feed latest;
    private int full;
    private Supplier<String> flaw = () -> "";
    /** Filters that have been filled up. */
    private final Set<Cell> filled = new LinkedHashSet<>();
    private Scene riders;
    private Supplier<String> lost = () -> "";
    private Cell box;
    private String fills = "";
    private List<Cell> track = List.of();
    private String cart = "";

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

    /** Its levers keep things in it while they are thrown: they are put back before anybody looks what came out. */
    ItemsProof holding() {
        holds = true;
        return this;
    }

    /** Where a shulker box lies round {@code at} that missed its hopper is told when not everything came. */
    ItemsProof losing(Scene scene, Cell at) {
        lost = () -> scene.drops().near(at, FAR).stream().filter(d -> Boxes.box(d.item())).findFirst().map(d -> "; a shulker box lies at " + d.cell().text()).orElse("");
        return this;
    }

    /** It fills the box at {@code at} with that item: with something else in there it is never full, and that is nobody's fault. */
    ItemsProof filling(Cell at, String item) {
        box = at;
        fills = item;
        return this;
    }

    /** Buttons that set it off once everything is in it. */
    ItemsProof startedBy(List<Cell> buttons) {
        starts = List.copyOf(buttons);
        return this;
    }

    /** What is wrong with it although everything came; empty for nothing. */
    ItemsProof unless(Supplier<String> flaw) {
        this.flaw = flaw;
        return this;
    }

    /** What goes in where a rail is goes into the cart on {@code track}, wherever that is; one of {@code type} is put on when there is none. */
    ItemsProof riding(Scene riders, List<Cell> track, String type) {
        this.riders = riders;
        this.track = List.copyOf(track);
        cart = type;
        return this;
    }

    private Set<Cell> places() {
        Set<Cell> out = new LinkedHashSet<>();
        wanted.forEach(w -> out.addAll(w.places));
        kept.forEach(k -> out.add(k.place));
        return out;
    }

    @Override
    protected void begin() {
        look(new ArrayDeque<>(places()), had, () -> {
            found.addAll(switches.stream().filter(this::on).toList());
            set(true, this::ride);
        });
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
            Cell under = was.cell().offset(0, -1, 0);
            Map<String, Integer> items = new LinkedHashMap<>(was.items());
            // a filter that is filled up takes no more than it holds
            kept.stream().filter(k -> k.place.equals(under) && filled.contains(under)).forEach(k -> items.computeIfPresent(k.item, (item, n) -> k.stack - inside(k)));
            ask(Act.PUT, under, items, inside -> feed());
        } else if (was.act() == Act.TAKE) cleared();
        else if (was.act() == Act.PUT && why.equals(NO_ROOM) && latest.rest > 0) {
            // it goes in bit by bit, and the bit before is still there
            if (++full < LOOKS) {
                feeds.addFirst(latest);
                watch(patience / LOOKS, () -> false, this::feed);
            } else end(Verdict.FAILS, "nothing takes the " + said(was.items().keySet().iterator().next()) + " out of what is at " + was.cell().text());
        }
        else super.missed(was, why);
    }

    /** Sets its levers to on or off; somebody may have left one that way already. */
    private void set(boolean on, Runnable then) {
        useAll(new ArrayDeque<>(switches.stream().filter(c -> on(c) != on).toList()), then);
    }

    private boolean on(Cell lever) {
        return "true".equals(BlockState.property(String.valueOf(world.state(lever)), "powered"));
    }

    private void useAll(Deque<Cell> all, Runnable then) {
        if (all.isEmpty()) then.run();
        else use(all.poll(), () -> useAll(all, then));
    }

    /** Without a cart nothing moves on a track: somebody puts one on. */
    private void ride() {
        if (track.isEmpty() || CartProof.cart(riders, track, track.getFirst()) != null) feed();
        else ask(Act.PUT, track.getFirst(), Map.of(cart, 1), inside -> feed());
    }

    private void feed() {
        Feed feed = feeds.poll();
        if (feed == null) {
            useAll(new ArrayDeque<>(starts), () -> watch(patience, () -> false, holds && !switches.isEmpty() ? () -> set(false, () -> watch(patience / LOOKS, () -> false, this::check)) : this::check));
            return;
        }
        latest = feed;
        Runnable next = () -> watch(feed.rest, () -> false, this::feed);
        if (!feed.spare) {
            Cell on = track.contains(feed.into) ? CartProof.cart(riders, track, track.getFirst()) : null, into = on == null ? feed.into : on;
            ask(feed.thrown ? Act.THROW : Act.PUT, into, feed.items, inside -> next.run());
            return;
        }
        looking = this::feed;
        ask(Act.LOOK, feed.into, Map.of(), inside -> {
            if (!inside.isEmpty()) feed();
            else ask(Act.PUT, feed.into, feed.items, now -> next.run());
        });
    }

    /** Looks whether it has come. */
    private void check() {
        has.clear();
        look(new ArrayDeque<>(places()), has, () -> {
            List<String> missing = new ArrayList<>();
            for (Wanted w : wanted) {
                int came = came(w);
                if (came >= w.count) continue;
                String other = other(w);
                missing.add(came + " of " + w.count + " " + w.item + " came into " + w.where + (other.isEmpty() ? "" : ", but " + other));
            }
            for (Kept k : kept) {
                int was = had.getOrDefault(k.place, Map.of()).getOrDefault(k.item, 0), is = was + gain(k.place, k.item);
                if (is * 2 >= was || hidden.containsKey(k.place)) continue;
                clear(gains(), () -> end(Verdict.FAILS, "the hopper at " + k.place.text() + " does not hold on to its " + said(k.item) + ": " + is + " of " + was + " are left"));
                return;
            }
            Kept shut = missing.isEmpty() ? shut() : null;
            if (shut != null) {
                if (filled.add(shut.place)) {
                    // it may only have been too empty to open: now it gets all it can hold, and some more
                    int more = shut.stack - inside(shut) + shut.feed.items.getOrDefault(shut.item, 1);
                    feeds.add(new Feed(shut.feed.into, shut.feed.thrown, Map.of(shut.item, more), false));
                    looks = 0;
                    feed();
                } else if (++looks < LOOKS) watch(patience, () -> false, this::check);
                else clear(gains(), () -> end(Verdict.FAILS, inside(shut) + " " + said(shut.item) + " are in its filter at " + shut.place.text() + ", and it lets nothing through"));
            } else if (missing.isEmpty()) {
                String wrong = flaw.get();
                if (!wrong.isEmpty()) clear(gains(), () -> end(Verdict.FAILS, wrong));
                else clear(gains(), () -> end(Verdict.WORKS, good));
            } else if (++looks < LOOKS) {
                watch(patience, () -> false, this::check);
            } else {
                boolean blind = wanted.stream().anyMatch(w -> w.places.stream().anyMatch(hidden::containsKey));
                String saw = String.join("; ", missing) + lost.get() + (blind ? "; nobody could look into " + String.join(" and ", hidden.keySet().stream().map(Cell::text).toList()) : "");
                clear(gains(), () -> besides(besides -> end(blind || !besides.isEmpty() ? Verdict.UNSURE : Verdict.FAILS, saw + besides)));
            }
        });
    }

    /** What is in the box that does not belong there, as the end of a sentence. */
    private void besides(Consumer<String> then) {
        if (box == null || !Drawing.bare(String.valueOf(world.state(box))).endsWith("shulker_box")) {
            then.accept("");
            return;
        }
        looking = () -> then.accept("");
        ask(Act.LOOK, box, Map.of(), inside -> {
            Map<String, Integer> more = new TreeMap<>(count(inside));
            more.remove(fills);
            then.accept(more.isEmpty() ? "" : "; the box in it holds " + String.join(" and ", more.entrySet().stream().map(e -> e.getValue() + " " + said(e.getKey())).toList()) + " besides, and is not full");
        });
    }

    /** A filter that has got something, and nothing of it has come out below. */
    private Kept shut() {
        return kept.stream().filter(k -> !k.beyond.isEmpty() && gain(k.place, k.item) > 0
            && k.beyond.stream().noneMatch(c -> hidden.containsKey(c) || gain(c, k.item) > 0)).findFirst().orElse(null);
    }

    private int inside(Kept filter) {
        return had.getOrDefault(filter.place, Map.of()).getOrDefault(filter.item, 0) + gain(filter.place, filter.item);
    }

    private int came(Wanted w) {
        int n = 0;
        for (Cell c : w.places) for (String item : items(c)) if (w.is.test(item) && !full(c, item)) n += gain(c, item);
        return n;
    }

    /** What was or is in it. */
    private Set<String> items(Cell c) {
        Set<String> out = new LinkedHashSet<>(had.getOrDefault(c, Map.of()).keySet());
        out.addAll(has.getOrDefault(c, Map.of()).keySet());
        return out;
    }

    /** What came of the same kind of item and is not what was wanted: a box that is half full, a bottle nothing was brewed in. */
    private String other(Wanted w) {
        Map<String, Integer> out = new TreeMap<>();
        for (Cell c : w.places) {
            for (String item : items(c)) if (ItemKey.exact(item) && !w.is.test(item) && gain(c, item) > 0) out.merge(Boxes.said(item), gain(c, item), Integer::sum);
        }
        return String.join(" and ", out.entrySet().stream().map(e -> e.getValue() + " " + e.getKey()).toList());
    }

    /** A filter that is not full yet keeps what it gets; one that is has to pass it on. */
    private boolean full(Cell c, String item) {
        return kept.stream().anyMatch(k -> k.place.equals(c) && k.item.equals(item) && had.getOrDefault(c, Map.of()).getOrDefault(item, 0) >= k.opens());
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
            for (Wanted w : wanted) if (w.places.contains(c)) for (String item : items(c)) if (w.is.test(item) && gain(c, item) > 0) more.put(item, gain(c, item));
            if (!more.isEmpty()) out.add(Map.entry(c, more));
        }
        return out;
    }

    private Deque<Map.Entry<Cell, Map<String, Integer>>> left;
    private Runnable after;

    /** Takes that out again, and sets the levers back. */
    private void clear(Deque<Map.Entry<Cell, Map<String, Integer>>> gains, Runnable then) {
        left = gains;
        // as they were
        after = () -> useAll(new ArrayDeque<>(switches.stream().filter(c -> on(c) != found.contains(c)).toList()), then);
        cleared();
    }

    private void cleared() {
        var one = left.poll();
        if (one == null) after.run();
        else ask(Act.TAKE, one.getKey(), one.getValue(), inside -> cleared());
    }
}
