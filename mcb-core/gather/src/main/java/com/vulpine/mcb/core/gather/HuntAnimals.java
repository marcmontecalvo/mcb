package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.consume.Hunger;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Hunts or shears animals until the step's items are held. Only a death the fight reports is a kill. */
final class HuntAnimals extends WorkTask {
    private enum Phase { CHOOSE, WALK, INTERACT, COLLECT }
    private final JobContext context;
    private final String type;
    private final String item;
    private final String tool;
    private final boolean shear;
    private final int count;
    private final int target;
    private final int radius;
    private final WalkRules rules;
    private final Set<String> used = new HashSet<>();
    private Entity entity;
    private int taken;
    private int before;
    private Phase phase = Phase.CHOOSE;
    private CollectDrops collect;
    private boolean last;

    HuntAnimals(GatherOps ops, JobContext context, String type, String item, String tool, boolean shear,
                int count, int wanted, int radius, WalkRules rules) {
        super(ops);
        this.context = context;
        this.type = type;
        this.item = item;
        this.tool = tool;
        this.shear = shear;
        this.count = count;
        this.target = held() + wanted;
        this.radius = radius;
        this.rules = rules;
    }

    @Override void advance(long tick) {
        switch (phase) {
            case CHOOSE -> choose(tick);
            case WALK, INTERACT -> settle(tick);
            case COLLECT -> {
                if (collect.tick(tick) != Status.RUNNING) next();
            }
        }
    }

    /**
     * Walking to an animal stops, and no other is chosen. A fight under way is finished, and the drops it leaves are
     * collected: a kill with its meat left lying would be lost, so the clean point is the collection done.
     */
    @Override void wrapUp() {
        last = true;
        if (phase != Phase.WALK) return;
        ops.cancel();
        next();
    }

    private List<Entity> visible() { return visible(ops.body, context, radius); }

    static List<Entity> visible(Body body, JobContext context, int radius) {
        var pose = body.pose();
        return context.entities().near(pose.x(), pose.y(), pose.z(), radius);
    }

    /** One of this kind that may be taken. */
    static boolean game(Entity e, String type) {
        return e.type().equals(type) && !e.player() && !e.has(Entity.BABY) && !e.has(Entity.TAMED) && !e.named();
    }

    private void choose(long tick) {
        if (held() >= target || taken >= count) {
            done();
            return;
        }
        if (last) {
            stopShort();
            return;
        }
        if (!shear && ops.body.vitals().health() <= Hunger.WEAK_HEALTH) {
            fail("low_health");
            return;
        }
        if (shear && !ops.body.inventory().has(tool, 1)) {
            fail("missing_tool");
            return;
        }
        var pose = ops.body.pose();
        var candidates = visible().stream().filter(e -> game(e, type) && (!shear || e.has(Entity.SHEARABLE)) && !used.contains(e.uuid()))
            .sorted(Comparator.comparingDouble((Entity e) -> pose.distanceTo(e.cell())).thenComparing(Entity::uuid)).toList();
        for (Entity next : candidates) {
            if (!ops.board.take(key(next), tick)) continue;
            entity = next;
            approach(tick);
            return;
        }
        if (!candidates.isEmpty()) defer("animal_claimed");
        else fail(used.isEmpty() ? "no_animals_in_view" : "animals_not_caught");
    }

    private void approach(long tick) {
        double range = shear ? 2 : 12;
        if (ops.body.pose().distanceTo(entity.cell()) <= range) {
            interact(tick);
        } else {
            phase = Phase.WALK;
            ops.walk(tick, Goal.near(entity.cell(), range), entity.cell(), rules.withPurpose(WalkPurpose.GATHER));
        }
    }

    private void interact(long tick) {
        phase = Phase.INTERACT;
        before = held();
        if (shear) {
            ops.start(tick, "shear", entity.cell(), () -> ops.body.useEntity(entity.uuid(), tool));
        } else {
            FightOrder.Tactic tactic = "minecraft:bow".equals(tool)
                ? FightOrder.Tactic.snipe(6, 12) : FightOrder.Tactic.hunt(tool != null);
            ops.start(tick, "hunt", entity.cell(), () -> ops.body.fight(
                new FightOrder(entity.uuid(), tool, tactic, 16, Hunger.WEAK_HEALTH, 400)));
        }
    }

    private void settle(long tick) {
        var result = ops.poll(tick);
        var live = visible().stream().filter(e -> e.uuid().equals(entity.uuid())).findFirst().orElse(null);
        // The animal runs while it is fought: its drops lie where it was last seen, not where it stood first.
        if (live != null) entity = live;
        if (result == null) return;
        if (!result.ok()) {
            if (phase == Phase.WALK && Action.hindered(result.reason())) {
                // The animal was not at fault: it stays a candidate, and the walk to it is asked again later.
                ops.board.release(key(entity));
                defer(result.reason());
            } else next();
            return;
        }
        if (phase == Phase.WALK) {
            if (live == null || !ops.board.take(key(entity), tick)) next();
            else approach(tick);
            return;
        }
        Cell where = entity.cell();
        if (!shear) {
            var report = result.action().fight().orElse(null);
            if (report == null || !report.killed()) {
                ops.failure("animal_got_away");
                next();
                return;
            }
            ops.killed++;
            if (report.where() != null) where = cell(report.where());
        }
        taken++;
        collect = CollectDrops.from(ops, context.drops(), List.of(item), where, tick, held() == before, rules);
        phase = Phase.COLLECT;
    }

    private static Cell cell(FightReport.At at) {
        return new Cell((int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z()));
    }

    /** The meat of a kill not yet brought in is the job's: the next body to hunt or mine near it follows it on. */
    @Override public void cancel() {
        if (phase == Phase.COLLECT) collect.cancel();
        super.cancel();
    }

    private void next() {
        used.add(entity.uuid());
        ops.board.release(key(entity));
        phase = Phase.CHOOSE;
    }

    private int held() { return ops.body.inventory().count(item); }
    private static ClaimKey key(Entity e) { return ClaimKey.zone("mob:" + e.uuid()); }
}
