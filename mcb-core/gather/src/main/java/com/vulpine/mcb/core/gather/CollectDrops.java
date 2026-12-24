package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Picks up what a watch follows, as far as each is worth the way. */
final class CollectDrops extends WorkTask {
    /** A new item's pickup delay is 10 ticks; a drop already within reach of the body gets that long first. */
    static final int PICKUP_WAIT_TICKS = 10;
    private static final int ARRIVED_WAIT_TICKS = 20;
    /** A drop two walks to it did not bring in cannot be had. */
    private static final int FAILED_WALKS = 2;
    private final DropWatch watch;
    private final List<String> items;
    private final Predicate<Drop> worth;
    private final long appear;
    private final WalkRules rules;
    private final Set<String> waited = new HashSet<>();
    /** Walks to a drop that did not bring it in: the drop's own, wherever the water carried it between them. */
    private record Tried(Cell last, int walks) { }

    /** What each drop has had of them, by uuid: after a walk to its cell the next goes onto that cell, if it still lies there. */
    private final Map<String, Tried> tried = new HashMap<>();
    private final int heldAtStart;
    private boolean walked;
    /** The walk just ended was cut short by another body, another job's cells or the clock: it says nothing of the drop. */
    private boolean hindered;
    private int held;
    private Drop chosen;
    private long pickup;
    private boolean seen;
    private boolean spare;
    /** Its watch is its own, made for it by {@link #from}; one it was given belongs to the task that gave it. */
    private boolean owns;

    /** Collects all that {@code watch} follows; until {@code appear} more may come. */
    CollectDrops(GatherOps ops, DropWatch watch, Collection<String> items, WalkRules rules, long appear, Predicate<Drop> worth) {
        super(ops);
        this.watch = watch;
        this.items = List.copyOf(items);
        this.rules = rules;
        this.appear = appear;
        this.worth = worth;
        this.held = this.heldAtStart = held();
    }

    /** Collects what came out of one cell, wherever it ended up. */
    static CollectDrops from(GatherOps ops, DropView drops, Collection<String> items, Cell origin, long tick, boolean mayAppear,
                             WalkRules rules) {
        // Where the body keeps what sank, this watch reads the same water and hands it on.
        var watch = ops.sunk == null ? new DropWatch(drops, items, null, null, ops.strays) : ops.sunk.sharing(drops, items, ops.strays);
        watch.at(origin, tick);
        var collect = new CollectDrops(ops, watch, items, rules, tick + (mayAppear ? DropWatch.APPEAR_TICKS : 0), drop -> true);
        collect.owns = true;
        return collect;
    }

    /**
     * Collects what the job's work left lying within the body's reach, of these items, as far as the body has room for
     * it: a drop it had no room for when it fell, once room is made. Null when nothing of it lies here with room.
     */
    static CollectDrops strays(GatherOps ops, DropView drops, Supplier<ReachWorld> world, Collection<String> items, WalkRules rules,
                               long tick) {
        if (ops.strays == null || ops.strays.isEmpty() || items.isEmpty()) return null;
        // What lies under water is handed to the body that keeps what sank, and fetched when it floats up.
        var watch = new DropWatch(drops, items, world, ops.sunk, ops.strays);
        watch.look(tick, ops.body.pose());
        var collect = new CollectDrops(ops, watch, items, rules, tick, drop -> true);
        collect.owns = true;
        if (watch.lying().stream().noneMatch(collect::room)) {
            watch.leaveStrays();
            return null;
        }
        return collect;
    }

    /** What it follows and has not brought in is the job's when it is cancelled: whoever works near it next follows it on. */
    @Override public void cancel() {
        if (owns) watch.leaveStrays();
        super.cancel();
    }

    /**
     * Marks the fetch as one of its own, for a drop that is no part of another task: on wrap-up it stops where it is.
     * Embedded in another task the collection is that task's clean point, and it goes on to the end.
     */
    CollectDrops spare() {
        spare = true;
        return this;
    }

    @Override void wrapUp() {
        if (!spare) return;
        ops.cancel();
        chosen = null;
        stopShort();
    }

    @Override void advance(long tick) {
        watch.look(tick, ops.body.pose());
        if (!watch.isEmpty()) seen = true;
        if (ops.active() && !arrived(tick)) return;
        if (chosen != null) {
            if (held() <= held && tick < pickup && watch.has(chosen.uuid())) {
                ops.waiting(tick, "pickup_delay");
                return;
            }
            settle();
        }
        choose(tick);
    }

    /** False while the walk goes on. */
    private boolean arrived(long tick) {
        if (!watch.has(chosen.uuid())) {
            ops.stop(tick);
            pickup = tick;
            return true;
        }
        var result = ops.poll(tick);
        if (result != null) {
            pickup = result.ok() ? tick + ARRIVED_WAIT_TICKS : tick;
            hindered = !result.ok() && Action.hindered(result.reason());
        }
        return result != null;
    }

    private void settle() {
        int now = held();
        if (now > held) ops.picked += now - held;
        else if (hindered) {
            // Asked again as it was: this task is embedded in work that leaves what it does not bring in, so it cannot defer.
            hindered = false;
        } else if (walked && watch.has(chosen.uuid())) {
            // A walk that ends with the drop still lying and not in is one failed walk to that drop; one the water carried
            // on meanwhile counts as much as one that lay still, or a drop adrift is chased until it comes to rest.
            var before = tried.get(chosen.uuid());
            int walks = before == null ? 1 : before.walks() + 1;
            if (walks >= FAILED_WALKS) watch.leave(chosen.uuid());
            else tried.put(chosen.uuid(), new Tried(chosen.cell(), walks));
        }
        chosen = null;
    }

    private void choose(long tick) {
        var from = ops.body.pose();
        var lying = watch.lying().stream().filter(worth).toList();
        // A drop the body has no room for is not walked up to: it would lie at its feet. Room is made for it first
        // (what came in unwanted is put away or thrown), and it is the job's to pick up from then on.
        var wanted = lying.stream().filter(this::room).toList();
        if (wanted.isEmpty() && !lying.isEmpty()) {
            watch.leaveStrays();
            done();
            return;
        }
        // A falling item has no cell yet: walking under it ends nowhere and would count as tried.
        // At any height: where a body could stand or swim to it is what counts, not how far above this one it lies.
        Drop drop = wanted.stream().filter(d -> DropWatch.inRange(d, from) || watch.settled(d, tick) && (watch.standable(d) || DropWatch.around(d).stream().anyMatch(ops.opens)))
            .min(Comparator.comparingDouble((Drop d) -> from.distanceTo(d.cell())).thenComparing(Drop::uuid)).orElse(null);
        if (drop == null) {
            // The spawn wait covers a break whose drop has not appeared yet; once one has, it is over.
            boolean appearing = !seen && held() <= heldAtStart && tick < appear;
            if (appearing || wanted.stream().anyMatch(d -> !watch.settled(d, tick))) ops.waiting(tick, "drops_falling_or_spawning");
            else done();
            return;
        }
        held = held();
        chosen = drop;
        // A fresh item cannot be picked up at once; one already at the feet would enter the inventory
        // while a walk to its cell is still planning (live run iron-raw q2), so it gets that delay first.
        walked = !DropWatch.inRange(drop, from) || !waited.add(drop.uuid());
        if (!walked) {
            pickup = tick + PICKUP_WAIT_TICKS;
            ops.waiting(tick, "pickup_delay");
            return;
        }
        Cell cell = drop.cell();
        var before = tried.get(drop.uuid());
        ops.walk(tick, Goal.standOn(before != null && cell.equals(before.last()) ? Set.of(cell) : watch.stands(drop)), cell, rules.withPurpose(WalkPurpose.PICKUP));
    }

    private boolean room(Drop drop) { return StepRules.room(List.of(drop.item()), ops.body.inventory(), ops.items); }

    private int held() { return items.stream().distinct().mapToInt(ops.body.inventory()::count).sum(); }
}
