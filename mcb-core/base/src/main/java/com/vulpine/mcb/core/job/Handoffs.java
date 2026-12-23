package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * The items one body has thrown to a teammate and that are the teammate's until it has them: two players who pass
 * something by throwing it do not expect a third to run over and take it. A {@link GiveStop} reserves what it throws here;
 * the hub gives every job a {@link #hide drop view} without the reserved items, so no pickup path (a build's deferred
 * pickups, a gather's clean-up, a round's stray collection) walks to them. Only the hand-off itself reads them, through
 * {@link DropView#withReserved()}.
 *
 * <p>A reservation names the items and the place they were thrown at, not their ids (a drop has no id before it
 * exists): it holds every stack of those items near the throw that was not lying there already. It ends when the
 * hand-off releases it, or at its {@code until} tick if the hand-off never got to.
 */
public final class Handoffs {
    /** How far from the throw a thrown item may lie (a throw flies 2 to 4 blocks and rolls on). */
    public static final double RADIUS = 12;

    /**
     * One hand-off's claim on what it threw.
     *
     * @param before the stacks lying near the throw when it was reserved: never part of it
     * @param until  the tick the reservation lapses by itself
     */
    public record Reservation(String thrower, String receiver, Set<String> items, double x, double y, double z,
                              Set<String> before, long until) {
        public Reservation {
            Objects.requireNonNull(thrower, "thrower");
            Objects.requireNonNull(receiver, "receiver");
            Set<String> ids = new TreeSet<>(); // what lies about shows its id, not its data
            for (String item : items) ids.add(ItemKey.id(item));
            items = Collections.unmodifiableSet(ids);
            before = Set.copyOf(before);
        }

        /** This stack is thrown by this hand-off's thrower, or is where it could be. */
        public boolean holds(Drop drop) {
            if (!items.contains(drop.item()) || before.contains(drop.uuid())) return false;
            double dx = drop.x() - x, dy = drop.y() - y, dz = drop.z() - z;
            return dx * dx + dy * dy + dz * dz <= RADIUS * RADIUS;
        }
    }

    private final List<Reservation> live = new ArrayList<>();

    /**
     * Reserves what {@code thrower} is about to throw to {@code receiver} from here, as {@code raw} sees the ground now.
     */
    public Reservation reserve(String thrower, String receiver, Collection<String> items, double x, double y, double z,
                               DropView raw, long until) {
        Set<String> lying = new HashSet<>();
        raw.withReserved().near(x, y, z, RADIUS).forEach(d -> lying.add(d.uuid()));
        Reservation r = new Reservation(thrower, receiver, new TreeSet<>(items), x, y, z, lying, until);
        live.add(r);
        return r;
    }

    /** Ends it: what it held is anyone's again. Releasing one twice, or one that lapsed, does nothing. */
    public void release(Reservation r) {
        live.remove(r);
    }

    /** Drops the reservations whose {@code until} tick is past. */
    public void expire(long tick) {
        live.removeIf(r -> tick > r.until());
    }

    /** The live reservations, oldest first. */
    public List<Reservation> live() {
        return List.copyOf(live);
    }

    /** Some hand-off holds this stack. */
    public boolean reserved(Drop drop) {
        return live.stream().anyMatch(r -> r.holds(drop));
    }

    /** The stacks of {@code raw} that this reservation holds. */
    public List<Drop> lying(Reservation r, DropView raw) {
        return raw.withReserved().near(r.x(), r.y(), r.z(), RADIUS).stream().filter(r::holds).toList();
    }

    /** {@code raw} as everyone but a hand-off sees it: without what is reserved. {@link DropView#withReserved()} gives it back. */
    public DropView hide(DropView raw) {
        DropView all = raw.withReserved();
        return new DropView() {
            @Override public List<Drop> near(double x, double y, double z, double radius) {
                return all.near(x, y, z, radius).stream().filter(d -> !reserved(d)).toList();
            }

            @Override public int despawnTicks() { return all.despawnTicks(); }

            @Override public DropView withReserved() { return all; }
        };
    }
}
