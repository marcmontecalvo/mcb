package com.vulpine.mcb.core.consume;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.Comparator;
import java.util.Map;
import java.util.function.Supplier;

/** Food from a teammate who carries some: the hungry body walks up to them and they toss half over. */
public final class TeammateFood implements FoodSource {
    private static final double NEAR = 3;
    private static final long WAIT_TICKS = 100;
    /** How long a tossed item flies before it is worth walking to. */
    private static final long TOSS_TICKS = 20;
    /** The walks up to the mate and to what they tossed. */
    private static final WalkRules WALK = WalkRules.OPEN.withPurpose(WalkPurpose.FEED);

    private final ItemFacts items;
    private final Supplier<Collection<Body>> peers;

    public TeammateFood(ItemFacts items, Supplier<Collection<Body>> peers) {
        this.items = items;
        this.peers = peers;
    }

    @Override public Task bring(Body body, long tick) {
        Body mate = peers.get().stream()
            .filter(p -> !p.id().equals(body.id()) && foodOf(p) != null)
            .min(Comparator.comparingDouble(p -> p.pose().distanceTo(body.pose().cell())))
            .orElse(null);
        return mate == null ? null : new Ask(body, mate);
    }

    /** The food a body carries the most of by points, or null. */
    private String foodOf(Body b) {
        return b.inventory().counts().entrySet().stream().filter(e -> items.isFood(e.getKey()) && e.getValue() > 0)
            .max(Comparator.comparingInt(e -> items.nutrition(e.getKey()) * 1000 + e.getValue()))
            .map(Map.Entry::getKey).orElse(null);
    }

    private final class Ask implements Task {
        private final Body hungry;
        private final Body mate;
        private Action walk;
        private Status status = Status.RUNNING;
        private String reason = "";
        private boolean thrown;
        private boolean stepped;
        private long waitEnds = -1;

        Ask(Body hungry, Body mate) {
            this.hungry = hungry;
            this.mate = mate;
        }

        private void end(Status s, String why) {
            status = s;
            reason = why;
        }

        @Override public Status tick(long tick) {
            if (status != Status.RUNNING) return status;
            if (hungry.inventory().counts().keySet().stream().anyMatch(items::isFood)) {
                end(Status.DONE, "");
                return status;
            }
            if (!thrown) {
                if (walk == null) {
                    if (hungry.busy()) return status;
                    Cell at = mate.pose().cell();
                    walk = hungry.goTo(new Goal.Near(at, NEAR, 2), WALK);
                }
                if (walk.status() == Action.Status.RUNNING) return status;
                if (walk.status() == Action.Status.FAILED) {
                    end(Status.FAILED, walk.reason());
                    return status;
                }
                String food = foodOf(mate);
                if (food == null) {
                    end(Status.FAILED, "teammate_out_of_food");
                    return status;
                }
                if (mate.busy()) return status; // the teammate is mid-action: ask again next tick
                int give = Math.ceilDiv(mate.inventory().count(food), 2);
                mate.drop(Map.of(food, give), hungry.pose().cell());
                thrown = true;
                waitEnds = tick + WAIT_TICKS;
                return status;
            }
            // What was tossed lies between the two or just past: a body steps up to its mate to take it, as a player does.
            if (!stepped && tick >= waitEnds - WAIT_TICKS + TOSS_TICKS && !hungry.busy()) {
                stepped = true;
                hungry.goTo(new Goal.Near(mate.pose().cell(), 1, 2), WALK);
            }
            if (tick >= waitEnds) end(Status.FAILED, "no_pickup");
            return status;
        }

        @Override public String reason() { return reason; }

        @Override public void cancel() {
            if (status != Status.RUNNING) return;
            if (walk != null && walk.status() == Action.Status.RUNNING) hungry.cancel();
            end(Status.FAILED, "cancelled");
        }
    }
}
