package com.vulpine.mcb.core.reach.drops;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;

/** The items that came out of a body's work, followed from where they appeared to wherever they end up. */
public final class DropWatch {
    /** An item may appear this long after the block is gone. */
    public static final int APPEAR_TICKS = 20;
    /** It appears this near to where it comes from; what lies further off is of somebody else's work. */
    private static final double APPEARS_WITHIN = 2.5;
    /** Where one is looked for first: it rarely goes further between two looks. */
    static final int AROUND = 10;
    /** Loaded space from any point in it: a server loads at most 32 chunks out. */
    static final int LOADED = 1024;
    /**
     * The most an item travels in a tick: its terminal fall, as gravity 0.04 and drag 0.98 settle at 0.04 * 0.98 / 0.02
     * = 1.96 blocks (EntityType.ITEM, ItemEntity.tick). Water carries it far slower, a throw or a dispenser starts it
     * slower, so no look can have missed more than this much per tick since it last saw the item.
     */
    static final double ITEM_SPEED = 1.96;
    /** Two of them become one where they are this near. */
    static final double MERGES_WITHIN = 1.5;
    /** One that has not moved further than this for so long lies there, or floats there. */
    private static final double REST_BLOCKS = 0.25;
    private static final int REST_TICKS = 15;
    /** One that has not come to rest by then is carried along. */
    private static final int RESTLESS_TICKS = 80;
    /** How far a player's box is stretched to pick up, and half an item: Player.aiStep, EntityType.ITEM. */
    private static final double SIDE = 0.3 + 1 + 0.125, DOWN = 0.5 + 0.25, UP = 1.8 + 0.5;
    /** Items lying this near a body are worth the few steps whatever else there is. */
    public static final int NEAR = 12;
    /** Where in its cell a body that arrived may stand, from the middle. */
    private static final double OFF_CENTRE = 0.3;

    private static final class Lying {
        Drop drop;
        Drop anchor;
        long since;
        long first;
        /** The tick it was last seen. */
        long seen;
    }

    private final DropView drops;
    private final Set<String> items;
    /** The world its water is read from; null where none is known, and nothing sinks. */
    private final Supplier<ReachWorld> world;
    /** Where what sank is handed on, to be had when it floats up; null for nowhere. */
    private final DropWatch keep;
    /** Where something broke or died, and until when its items may yet appear. */
    private final Map<Cell, Long> origins = new LinkedHashMap<>();
    private final Map<String, Lying> lying = new TreeMap<>();
    private final Set<String> left = new HashSet<>();
    /** What lay under water at the last look, with no cell out of it to be picked up from. */
    private final Set<String> sunk = new HashSet<>();

    /** Where the job keeps what a cancelled task left; null for nowhere. */
    private final Strays strays;

    public DropWatch(DropView drops, Collection<String> items) {
        this(drops, items, null, null);
    }

    public DropWatch(DropView drops, Collection<String> items, Supplier<ReachWorld> world, DropWatch keep) {
        this(drops, items, world, keep, null);
    }

    /** One that takes up what the job's cancelled tasks left near its body, and leaves what it follows there if it is cancelled. */
    public DropWatch(DropView drops, Collection<String> items, Supplier<ReachWorld> world, DropWatch keep, Strays strays) {
        this.drops = drops;
        this.items = new HashSet<>(items);
        this.world = world;
        this.keep = keep;
        this.strays = strays;
    }

    /** Something at this cell gave, or is about to give, its items. */
    public void at(Cell origin, long tick) {
        origins.put(origin, tick + APPEAR_TICKS);
    }

    /** Something at this cell gave these items, which are followed from here on along with the rest. */
    public void at(Cell origin, long tick, Collection<String> gives) {
        items.addAll(gives);
        at(origin, tick);
    }

    /** A look with nobody known to be picking things up. */
    public void look(long tick) { look(tick, null); }

    /**
     * Follows what lies. One that is gone from where it was is looked for only as far as it can have gone since it was
     * last seen, and not at all where it was in {@code body}'s reach (null: not known): that body took it.
     */
    public void look(long tick, Pose body) {
        if (strays != null && body != null) takeStrays(tick, body);
        origins.values().removeIf(until -> until < tick);
        var found = new TreeMap<String, Drop>();
        origins.keySet().forEach(c -> see(drops.near(c.x() + 0.5, c.y() + 0.5, c.z() + 0.5, APPEARS_WITHIN), found));
        for (Lying one : lying.values()) {
            Drop was = one.drop;
            var around = drops.near(was.x(), was.y(), was.z(), AROUND);
            var same = withUuid(around, was);
            // One that went further between two looks (thrown, carried by water) is still the same item.
            if (same.isEmpty() && !(body != null && inRange(was, body))) {
                double reach = Math.min(LOADED, (tick - one.seen) * ITEM_SPEED);
                if (reach > AROUND) same = withUuid(drops.near(was.x(), was.y(), was.z(), reach), was);
            }
            see(same.isEmpty() ? merged(around, was) : same, found);
        }
        lying.keySet().retainAll(found.keySet());
        found.values().forEach(d -> note(d, tick));
        sunk.clear();
        if (world == null || lying.isEmpty()) return;
        ReachWorld water = world.get();
        for (Lying one : lying.values()) {
            if (!sunk(one.drop, water)) continue;
            sunk.add(one.drop.uuid());
            if (keep != null) keep.follow(one.drop, tick);
        }
    }

    /** What another task left of these items within the body's reach is followed from here on, as last seen. */
    private void takeStrays(long tick, Pose body) {
        strays.take(items, cell -> closeBy(cell, body), tick, new Strays.Taker() {
            @Override public void drop(Drop drop, long seen) {
                if (left.contains(drop.uuid())) return;
                note(drop, tick);
                lying.get(drop.uuid()).seen = seen;
            }

            @Override public void origin(Cell cell, long until) { origins.merge(cell, until, Math::max); }
        });
    }

    /**
     * The task that followed this is cancelled: what it still waits for is of the job, for whoever works nearby next.
     * What sank is already with the body that keeps it.
     */
    public void leaveStrays() {
        if (strays != null) handOver(strays, false);
    }

    /**
     * The body that keeps what sank leaves the job: all it follows, sunk or not, is of the job from here on, for
     * whoever works near it next (its own watch then hands it on to the body that keeps it).
     */
    public void leaveAll(Strays to) {
        handOver(to, true);
    }

    private void handOver(Strays to, boolean sunkToo) {
        int despawn = drops.despawnTicks();
        var lost = lying.values().stream().filter(l -> sunkToo || !sunk.contains(l.drop.uuid()))
            .map(l -> new Strays.Lost(l.drop, l.seen, l.seen + Strays.expiryTicks(l.drop, despawn))).toList();
        var coming = origins.entrySet().stream().map(e -> new Strays.Origin(e.getKey(), e.getValue(), Set.copyOf(items))).toList();
        to.leave(new Strays.Left(lost, coming));
        lying.clear();
        origins.clear();
    }

    static List<Drop> withUuid(List<Drop> near, Drop was) {
        return near.stream().filter(d -> d.uuid().equals(was.uuid())).toList();
    }

    /** What it became part of: stacks lying where it was. */
    static List<Drop> merged(List<Drop> near, Drop was) {
        return near.stream().filter(d -> Math.sqrt(Math.pow(d.x() - was.x(), 2) + Math.pow(d.y() - was.y(), 2)
            + Math.pow(d.z() - was.z(), 2)) <= MERGES_WITHIN).toList();
    }

    /** A watch of one cell's work that reads the same water and hands what sank on to this one, to be had when it floats up. */
    public DropWatch sharing(DropView other, Collection<String> otherItems, Strays strays) {
        return new DropWatch(other, otherItems, world, this, strays);
    }

    /** Followed from now on, as it lay under water when handed over. */
    public void follow(Drop drop, long tick) {
        if (left.contains(drop.uuid())) return;
        items.add(drop.item());
        note(drop, tick);
        sunk.add(drop.uuid());
    }

    private void see(List<Drop> near, Map<String, Drop> found) {
        near.stream().filter(d -> items.contains(d.item()) && !left.contains(d.uuid())).forEach(d -> found.put(d.uuid(), d));
    }

    private void note(Drop drop, long tick) {
        Lying one = lying.computeIfAbsent(drop.uuid(), id -> {
            var fresh = new Lying();
            fresh.first = tick;
            return fresh;
        });
        one.drop = drop;
        one.seen = tick;
        if (one.anchor != null && Math.abs(drop.x() - one.anchor.x()) <= REST_BLOCKS
            && Math.abs(drop.y() - one.anchor.y()) <= REST_BLOCKS && Math.abs(drop.z() - one.anchor.z()) <= REST_BLOCKS) return;
        one.anchor = drop;
        one.since = tick;
    }

    /** Not again: it cannot be had. */
    public void leave(String uuid) {
        left.add(uuid);
        lying.remove(uuid);
    }

    /** It lies about to be had: followed, and not sunk. */
    public boolean has(String uuid) { return lying.containsKey(uuid) && !sunk.contains(uuid); }

    /** Something it was told of may yet give items: its {@link #APPEAR_TICKS} are not over at the last look. */
    public boolean expecting() { return !origins.isEmpty(); }

    /** Something may yet appear where a block gave in one of these cells. */
    public boolean expecting(java.util.function.Predicate<Cell> where) { return origins.keySet().stream().anyMatch(where); }

    /** Nothing appeared, sunk or not. */
    public boolean isEmpty() { return lying.isEmpty(); }

    /** What lies about to be had; what sank is not, until it floats up. */
    public List<Drop> lying() { return lying.values().stream().map(l -> l.drop).filter(d -> !sunk.contains(d.uuid())).toList(); }

    public boolean sunk(String uuid) { return sunk.contains(uuid); }

    /** How many items lie about to be had. */
    public int count() { return lying().stream().mapToInt(Drop::count).sum(); }

    /** It is where it will stay, or will never stay anywhere. */
    public boolean settled(Drop drop, long tick) {
        Lying one = lying.get(drop.uuid());
        return drop.onGround() || one != null && (tick - one.since >= REST_TICKS || tick - one.first >= RESTLESS_TICKS);
    }

    /**
     * Ticks until it despawns, as far as is known: the lifetime it reported when last seen, less the ticks since; one
     * that reported none has the server's despawn from when it was first seen. {@link Long#MAX_VALUE} for one that never
     * despawns or is not followed.
     */
    public long ticksLeft(Drop drop, long tick) {
        Lying one = lying.get(drop.uuid());
        if (one == null) return Long.MAX_VALUE;
        int reported = one.drop.ticksLeft();
        if (reported == Drop.UNLIMITED_LIFETIME) return Long.MAX_VALUE;
        if (reported != Drop.UNKNOWN_LIFETIME) return reported - (tick - one.seen);
        int despawn = drops.despawnTicks();
        if (despawn <= 0 || despawn == DropView.NEVER_DESPAWN) return Long.MAX_VALUE;
        return despawn - (tick - one.first);
    }

    /** Worth the few steps whatever else there is. */
    public static boolean closeBy(Cell cell, Pose body) { return body.distanceTo(cell) <= NEAR; }

    /** The body picks it up where it is, as soon as its pickup delay is over. */
    public static boolean inRange(Drop drop, Pose body) {
        return inRange(drop, body.x(), body.y(), body.z(), SIDE);
    }

    /** Every cell a body picks it up from, wherever in the cell it comes to stand. */
    public static Set<Cell> around(Drop drop) {
        Cell own = drop.cell();
        var cells = new TreeSet<>(Set.of(own));
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = -2; y <= 1; y++) {
                    Cell cell = own.offset(x, y, z);
                    if (inRange(drop, cell.x() + 0.5, cell.y(), cell.z() + 0.5, SIDE - OFF_CENTRE)) cells.add(cell);
                }
            }
        }
        return cells;
    }

    /**
     * Where a body may stand or swim to pick it up, at any height: the known places, never under water (no walk ends
     * under water). Where none is known, every cell it picks up from, and the walk says.
     */
    public Set<Cell> stands(Drop drop) {
        Set<Cell> all = around(drop);
        if (world == null) return all;
        ReachWorld water = world.get();
        var open = new TreeSet<Cell>();
        all.stream().filter(c -> open(water, c)).forEach(open::add);
        return open.isEmpty() ? all : open;
    }

    /** Every cell a body would pick it up from, whether or not there is a floor in it yet. */
    public Set<Cell> within(Drop drop) {
        return around(drop);
    }

    /** A place is known where a body could stand or swim to pick it up; with no world, that is not known to be wrong. */
    public boolean standable(Drop drop) {
        if (world == null) return true;
        ReachWorld water = world.get();
        return around(drop).stream().anyMatch(c -> open(water, c));
    }

    /**
     * In water with no place to be picked up from that a body could be at: only a diver gets it there. Items float, so
     * one that sank comes up again.
     */
    private static boolean sunk(Drop drop, ReachWorld water) {
        return wet(water, drop.cell()) && around(drop).stream().noneMatch(c -> open(water, c));
    }

    /**
     * A place a body can be that is not under water, as far as the cells around it are known: standing on a floor with
     * room above, or afloat at the surface with its head in the air. Whether it can walk there is for the walk to say.
     */
    private static boolean open(ReachWorld water, Cell cell) {
        if (submerged(water, cell)) return false;
        if (water.standable(cell)) return true;
        Cell above = cell.offset(0, 1, 0);
        if (wet(water, cell)) return free(water, cell) && free(water, above);
        return wet(water, cell.offset(0, -1, 0)) && free(water, cell) && free(water, above);
    }

    /** Known, and nothing in it to stop a body. */
    private static boolean free(ReachWorld water, Cell cell) { return water.state(cell) != null && water.collision(cell).isEmpty(); }

    private static boolean submerged(ReachWorld water, Cell cell) { return wet(water, cell) && wet(water, cell.offset(0, 1, 0)); }

    /** Water, flowing or not, a water plant or a waterlogged block: as reach reads it. */
    private static boolean wet(ReachWorld water, Cell cell) {
        String state = water.state(cell);
        if (state == null) return false;
        var fluid = water.blocks().fluid(state);
        return fluid == BlockTable.Fluid.WATER || fluid == BlockTable.Fluid.FLOWING_WATER;
    }

    private static boolean inRange(Drop drop, double x, double y, double z, double side) {
        return Math.abs(drop.x() - x) < side && Math.abs(drop.z() - z) < side && drop.y() > y - DOWN && drop.y() < y + UP;
    }
}
