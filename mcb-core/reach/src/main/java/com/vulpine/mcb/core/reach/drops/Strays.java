package com.vulpine.mcb.core.reach.drops;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * What the job's bodies left lying when a task was cancelled under them (a body that left, died or stalled): the
 * items that came out of their work and were not brought in. They belong to the job, not to the body or its task, so
 * whoever works near them next follows them on. Strays expire after pickup, despawn, or at most {@link #MAX_LIFETIME}.
 */
public final class Strays {
    /** Maximum time (5 minutes in ticks) a stray entry stays before expiring even if the world despawn timer is longer or off. */
    public static final long MAX_LIFETIME = DropView.VANILLA_DESPAWN;

    /** An item a watch followed, when it was last seen, and the tick by which it expires. */
    public record Lost(Drop drop, long seen, long expires) {
        public Lost(Drop drop, long seen) {
            this(drop, seen, seen + expiryTicks(drop, DropView.VANILLA_DESPAWN));
        }
    }

    /** Where something broke and its items had not all appeared yet, for the items the watch followed. */
    public record Origin(Cell cell, long until, Set<String> items) { }

    /** What one watch hands over: its drops and where more may yet appear. */
    public record Left(List<Lost> drops, List<Origin> origins) { }

    /** What a watch takes up. */
    public interface Taker {
        void drop(Drop drop, long seen);

        void origin(Cell cell, long until);
    }

    private final Map<String, Lost> drops = new TreeMap<>();
    private final List<Origin> origins = new ArrayList<>();

    /** How many ticks from {@code seen} until {@code drop} expires: {@code min(5 min, server despawn, item ticksLeft)}. */
    public static long expiryTicks(Drop drop, int serverDespawnTicks) {
        long server = serverDespawnTicks <= 0 || serverDespawnTicks == DropView.NEVER_DESPAWN
            ? Long.MAX_VALUE : serverDespawnTicks;
        long item = drop.ticksLeft() == Drop.UNKNOWN_LIFETIME ? server
            : drop.ticksLeft() == Drop.UNLIMITED_LIFETIME ? Long.MAX_VALUE : drop.ticksLeft();
        return Math.min(MAX_LIFETIME, Math.min(server, item));
    }

    /** Given up by a task that was cancelled. */
    public void leave(Left left) {
        left.drops().forEach(l -> drops.put(l.drop().uuid(), l));
        origins.addAll(left.origins());
    }

    /** Drops strays and spawn origins whose expiry tick has been reached. */
    public void prune(long tick) {
        origins.removeIf(o -> o.until() < tick);
        drops.values().removeIf(l -> tick >= l.expires());
    }

    /**
     * Drops expired entries, removes any whose loaded cell no longer holds the item (picked up or despawned early),
     * and refreshes remaining entries' positions without ever extending their expiry past {@link #MAX_LIFETIME}.
     */
    public void prune(DropView dropView, WorldView world, long tick) {
        prune(tick);
        if (drops.isEmpty() || dropView == null) return;
        for (String id : List.copyOf(drops.keySet())) {
            Lost lost = drops.get(id);
            if (lost == null) continue;
            Drop was = lost.drop();
            if (world != null && world.state(was.cell()) == null) continue;
            var around = dropView.near(was.x(), was.y(), was.z(), DropWatch.AROUND);
            var exact = DropWatch.withUuid(around, was);
            if (exact.isEmpty()) {
                double reach = Math.min(DropWatch.LOADED, Math.max(0, tick - lost.seen()) * DropWatch.ITEM_SPEED);
                if (reach > DropWatch.AROUND) {
                    exact = DropWatch.withUuid(dropView.near(was.x(), was.y(), was.z(), reach), was);
                }
            }
            if (!exact.isEmpty()) {
                Drop now = exact.getFirst();
                long expires = Math.min(lost.expires(), tick + expiryTicks(now, dropView.despawnTicks()));
                if (tick >= expires) drops.remove(id);
                else drops.put(id, new Lost(now, tick, expires));
                continue;
            }
            boolean merged = DropWatch.merged(around, was).stream().anyMatch(d -> d.item().equals(was.item()));
            if (!merged) drops.remove(id);
        }
    }

    /**
     * Hands what is of these items and within reach of the body (as {@code near} says, for a cell) to {@code taker}:
     * from then on it is that watch's, until its task is cancelled in turn. What expired or no longer can appear is dropped.
     */
    public void take(Collection<String> items, Predicate<Cell> near, long tick, Taker taker) {
        if (drops.isEmpty() && origins.isEmpty()) return;
        prune(tick);
        var mine = drops.values().stream().filter(l -> items.contains(l.drop().item()) && near.test(l.drop().cell())).toList();
        mine.forEach(l -> {
            drops.remove(l.drop().uuid());
            taker.drop(l.drop(), l.seen());
        });
        var coming = origins.stream().filter(o -> items.stream().anyMatch(o.items()::contains) && near.test(o.cell())).toList();
        origins.removeAll(coming);
        coming.forEach(o -> taker.origin(o.cell(), o.until()));
    }

    public boolean isEmpty() { return drops.isEmpty() && origins.isEmpty(); }
}
