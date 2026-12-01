package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Pose;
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

/** The items that came out of a body's work, followed from where they appeared to wherever they end up. */
final class DropWatch {
    /** An item may appear this long after the block is gone. */
    static final int APPEAR_TICKS = 20;
    /** It appears this near to where it comes from; what lies further off is of somebody else's work. */
    private static final double APPEARS_WITHIN = 2.5;
    /** How far one gets between two looks. */
    private static final int AROUND = 10;
    /** Two of them become one where they are this near. */
    private static final double MERGES_WITHIN = 1.5;
    /** One that has not moved further than this for so long lies there, or floats there. */
    private static final double REST_BLOCKS = 0.25;
    private static final int REST_TICKS = 15;
    /** One that has not come to rest by then is carried along. */
    private static final int RESTLESS_TICKS = 80;
    /** How far a player's box is stretched to pick up, and half an item: Player.aiStep, EntityType.ITEM. */
    private static final double SIDE = 0.3 + 1 + 0.125, DOWN = 0.5 + 0.25, UP = 1.8 + 0.5;
    /** Where in its cell a body that arrived may stand, from the middle. */
    private static final double OFF_CENTRE = 0.3;

    private static final class Lying {
        Drop drop;
        Drop anchor;
        long since;
        long first;
    }

    private final DropView drops;
    private final Set<String> items;
    /** Where something broke or died, and until when its items may yet appear. */
    private final Map<Cell, Long> origins = new LinkedHashMap<>();
    private final Map<String, Lying> lying = new TreeMap<>();
    private final Set<String> left = new HashSet<>();

    DropWatch(DropView drops, Collection<String> items) {
        this.drops = drops;
        this.items = Set.copyOf(items);
    }

    /** Something at this cell gave, or is about to give, its items. */
    void at(Cell origin, long tick) {
        origins.put(origin, tick + APPEAR_TICKS);
    }

    void look(long tick) {
        origins.values().removeIf(until -> until < tick);
        var found = new TreeMap<String, Drop>();
        origins.keySet().forEach(c -> see(drops.near(c.x() + 0.5, c.y() + 0.5, c.z() + 0.5, APPEARS_WITHIN), found));
        for (Lying one : lying.values()) {
            Drop was = one.drop;
            var near = drops.near(was.x(), was.y(), was.z(), AROUND).stream().filter(d -> d.uuid().equals(was.uuid())).toList();
            see(near.isEmpty() ? drops.near(was.x(), was.y(), was.z(), MERGES_WITHIN) : near, found);
        }
        lying.keySet().retainAll(found.keySet());
        found.values().forEach(d -> note(d, tick));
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
        if (one.anchor != null && Math.abs(drop.x() - one.anchor.x()) <= REST_BLOCKS
            && Math.abs(drop.y() - one.anchor.y()) <= REST_BLOCKS && Math.abs(drop.z() - one.anchor.z()) <= REST_BLOCKS) return;
        one.anchor = drop;
        one.since = tick;
    }

    /** Not again: it cannot be had. */
    void leave(String uuid) {
        left.add(uuid);
        lying.remove(uuid);
    }

    boolean has(String uuid) { return lying.containsKey(uuid); }

    boolean isEmpty() { return lying.isEmpty(); }

    List<Drop> lying() { return lying.values().stream().map(l -> l.drop).toList(); }

    /** How many items lie about. */
    int count() { return lying.values().stream().mapToInt(l -> l.drop.count()).sum(); }

    /** It is where it will stay, or will never stay anywhere. */
    boolean settled(Drop drop, long tick) {
        Lying one = lying.get(drop.uuid());
        return drop.onGround() || one != null && (tick - one.since >= REST_TICKS || tick - one.first >= RESTLESS_TICKS);
    }

    /** The body picks it up where it is, as soon as its pickup delay is over. */
    static boolean inRange(Drop drop, Pose body) {
        return inRange(drop, body.x(), body.y(), body.z(), SIDE);
    }

    /** Every cell a body picks it up from, wherever in the cell it comes to stand. */
    static Set<Cell> around(Drop drop) {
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

    private static boolean inRange(Drop drop, double x, double y, double z, double side) {
        return Math.abs(drop.x() - x) < side && Math.abs(drop.z() - z) < side && drop.y() > y - DOWN && drop.y() < y + UP;
    }
}
