package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * What the crew's work let fall that it wants back. The scaffolding of its towers: a tower whose foot is taken out comes
 * down as items, and so does a block broken out of reach. And a block of the build's own materials broken out of a
 * watched cell (one placed wrong, or in the way): run 20261207T064200753928Z left two such detector rails lying and failed
 * the job for want of redstone to craft them again. A player goes and picks it up before it despawns, and does not call
 * the job done while it lies about; so does the crew. Each item is followed from the cell it gave out of to wherever it
 * comes to rest, and one body goes for each.
 */
final class Fallen {
    static final String ITEM = ItemIds.SCAFFOLDING;
    /** A drop two walks to it did not bring in cannot be had. */
    static final int FAILED_WALKS = 2;

    private final DropWatch watch;
    /** The items of a gone block the build uses, by its state; empty for one it does not. */
    private final Function<String, Collection<String>> wanted;
    /** Who goes for which drop, by uuid. */
    private final Map<String, String> going = new HashMap<>();
    private final Map<String, Integer> failed = new HashMap<>();
    private long looked = Long.MIN_VALUE;

    Fallen(DropView drops, Supplier<ReachWorld> world, Function<String, Collection<String>> wanted) {
        this.watch = new DropWatch(drops, List.of(ITEM), world, null);
        this.wanted = wanted;
    }

    /**
     * A block changed: scaffolding gone gives its item, and so does a block of the build's materials that was broken (not
     * merely turned or opened), wherever the item ends up.
     */
    void changed(Cell cell, String was, String now, long tick) {
        if (States.isScaffolding(was)) {
            if (!States.isScaffolding(now)) watch.at(cell, tick);
            return;
        }
        if (was == null || States.parse(was).name().equals(now == null ? null : States.parse(now).name())) return;
        Collection<String> items = wanted.apply(was);
        if (!items.isEmpty()) watch.at(cell, tick, items);
    }

    /** Follows what lies, once a tick: a drop that is gone was picked up, by whoever. */
    void look(long tick) {
        if (tick == looked) return;
        looked = tick;
        watch.look(tick);
        going.keySet().removeIf(uuid -> !watch.has(uuid));
    }

    /** Some lies about to be had, or may yet appear where scaffolding just gave. */
    boolean open() {
        return watch.expecting() || !watch.lying().isEmpty();
    }

    /**
     * The nearest drop for {@code worker} to go for from {@code from}, now claimed by it: one at rest with a place to
     * pick it up from that nobody else goes for. Null when there is none (yet).
     */
    Drop claim(String worker, Pose from, long tick) {
        Drop drop = watch.lying().stream()
            .filter(d -> !going.containsKey(d.uuid()) || going.get(d.uuid()).equals(worker))
            .filter(d -> watch.settled(d, tick) && watch.standable(d))
            .min(Comparator.comparingDouble((Drop d) -> from.distanceTo(d.cell())).thenComparing(Drop::uuid))
            .orElse(null);
        if (drop != null) going.put(drop.uuid(), worker);
        return drop;
    }

    /** Where a body may stand to pick it up. */
    Set<Cell> stands(Drop drop) {
        return watch.stands(drop);
    }

    /** It still lies about to be had. */
    boolean lies(Drop drop) {
        return watch.has(drop.uuid());
    }

    /**
     * {@code worker}'s go for the drop is over. A walk that was cut short by another body or the clock says nothing of
     * it; one that ended with it still lying there is a failed one, and after {@link #FAILED_WALKS} it is left.
     */
    void ended(String worker, Drop drop, boolean failedWalk) {
        going.remove(drop.uuid(), worker);
        if (!failedWalk || !watch.has(drop.uuid())) return;
        if (failed.merge(drop.uuid(), 1, Integer::sum) >= FAILED_WALKS) watch.leave(drop.uuid());
    }

    /** {@code worker} goes for nothing any more (it left or stopped). */
    void release(String worker) {
        going.values().removeIf(worker::equals);
    }
}
