package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class CollectDrops extends WorkTask {
    /** A new item's pickup delay is 10 ticks; a drop already within reach of the body gets that long first. */
    static final int PICKUP_WAIT_TICKS = 10;
    private static final double PICKUP_REACH = 0.8;
    private static final double BODY_HEIGHT = 1.8;
    private final Set<String> waited = new HashSet<>();
    private boolean walked;
    private final DropView drops;
    private final List<String> items;
    private final Cell origin;
    private final long appear;
    private final long fall;
    private final Set<String> tried = new HashSet<>();
    private final WalkRules rules;
    private int beforeWalk;
    private String dropId;
    private long pickup;
    private final int pickedAtStart;
    private boolean seen;

    CollectDrops(GatherOps ops, DropView drops, List<String> items, Cell origin, long tick,
                 boolean mayAppear, WalkRules rules) {
        super(ops);
        this.drops = drops;
        this.items = List.copyOf(items);
        this.origin = origin;
        this.rules = rules;
        this.appear = tick + (mayAppear ? 20 : 0);
        this.fall = tick + 80;
        this.pickedAtStart = ops.picked;
    }

    @Override void advance(long tick) {
        if (ops.active()) {
            var result = ops.poll(tick);
            if (result == null) return;
            pickup = result.ok() ? tick + 20 : tick;
        }
        if (dropId != null) {
            int collected = held() - beforeWalk;
            if (collected <= 0 && tick < pickup && drops.near(origin, 10).stream().anyMatch(d -> d.uuid().equals(dropId))) {
                ops.waiting(tick, "pickup_delay");
                return;
            }
            if (collected > 0) ops.picked += collected;
            else if (walked) tried.add(dropId);
            dropId = null;
        }
        var nearby = drops.near(origin, 10).stream().filter(d -> items.contains(d.item()) && !tried.contains(d.uuid())).toList();
        // The spawn wait covers a break whose drop has not appeared yet; once one has, it is over.
        if (!nearby.isEmpty() || !tried.isEmpty() || ops.picked > pickedAtStart) seen = true;
        var from = ops.body.pose();
        // A falling item has no cell yet: walking under it ends nowhere and would count as tried.
        Drop drop = nearby.stream().filter(d -> d.y() <= from.y() + 2 && (d.onGround() || inPickupRange(d, from)))
            .min(Comparator.comparingDouble((Drop d) -> from.distanceTo(d.cell())).thenComparing(Drop::uuid)).orElse(null);
        if (drop == null) {
            if (!seen && tick < appear || !nearby.isEmpty() && tick < fall) ops.waiting(tick, "drops_falling_or_spawning");
            else done();
            return;
        }
        beforeWalk = held();
        dropId = drop.uuid();
        // A fresh item cannot be picked up at once; one already at the feet would enter the inventory
        // while a walk to its cell is still planning (live run iron-raw q2), so it gets that delay first.
        walked = waited.contains(drop.uuid()) || !inPickupRange(drop, from);
        if (!walked) {
            waited.add(drop.uuid());
            pickup = tick + PICKUP_WAIT_TICKS;
            ops.waiting(tick, "pickup_delay");
            return;
        }
        // Stand on the item's own cell, as the Python stand_on goal did.
        ops.walk(tick, Goal.standOn(drop.cell()), drop.cell(), rules);
    }

    private static boolean inPickupRange(Drop drop, Pose body) {
        double rise = drop.y() - body.y();
        return Math.hypot(drop.x() - body.x(), drop.z() - body.z()) <= PICKUP_REACH && rise >= 0 && rise <= BODY_HEIGHT;
    }

    private int held() { return items.stream().distinct().mapToInt(ops.body.inventory()::count).sum(); }
}
