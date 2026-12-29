package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class CraftItems extends WorkTask {
    private enum Phase { CHOOSE, PLACE_LOCAL, WALK, CRAFT, RECOVER, COLLECT }
    private final GatherStep.Craft step;
    private final GamePack pack;
    private final SupplyLedger supply;
    private final WalkRules rules;
    private final DropView drops;
    private GatherStation local;
    private CollectDrops collect;
    private Cell table;
    private Phase phase = Phase.CHOOSE;
    private String craftFailure;
    private int before;

    CraftItems(GatherOps ops, GatherStep.Craft step, GamePack pack, SupplyLedger supply, WalkRules rules, DropView drops) {
        super(ops);
        this.step = step;
        this.pack = pack;
        this.supply = supply;
        this.rules = rules;
        this.drops = drops;
    }

    @Override void advance(long tick) {
        if (phase == Phase.CHOOSE) {
            choose(tick);
            return;
        }
        if (phase == Phase.PLACE_LOCAL) {
            Task.Status status = local.tick(tick);
            if (status == Status.DONE && local.stoppedShort()) stopShort();
            else if (status == Status.DONE) {
                table = local.cell();
                craft(tick);
            } else if (status == Status.FAILED) {
                // Its spot's walk was cut short, not the spot's fault: this craft is asked again, as the station's was.
                if (local.deferred()) defer(local.reason());
                else fail(local.reason());
            }
            return;
        }
        if (phase == Phase.COLLECT) {
            if (collect.tick(tick) != Status.RUNNING) endCraft();
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        switch (phase) {
            case WALK -> {
                if (result.ok()) craft(tick);
                else failUnlessHindered(result.reason());
            }
            case CRAFT -> {
                ops.crafted += Math.max(0, ops.body.inventory().count(step.result()) - before);
                if (!result.ok()) craftFailure = result.reason();
                if (local == null) endCraft();
                else {
                    phase = Phase.RECOVER;
                    String tool = new ToolPolicy(pack).breaking("minecraft:crafting_table", "hand", ops.body.inventory(), ops.needed()).tool();
                    ops.start(tick, "recover_crafting_table", table, () -> ops.body.breakBlock(table, tool));
                }
            }
            case RECOVER -> {
                if (!result.ok()) fail(result.reason());
                else {
                    collect = CollectDrops.from(ops, drops, List.of("minecraft:crafting_table"), table, tick, false, rules);
                    phase = Phase.COLLECT;
                }
            }
            default -> throw new IllegalStateException("unexpected craft phase " + phase);
        }
    }

    /**
     * Before a table is in use it stops: on the way to one, or on the way to a place for its own. Once its own table
     * is down, finishing is the clean point: the craft is made and the table taken up again, so none is left behind.
     */
    @Override void wrapUp() {
        if (phase == Phase.PLACE_LOCAL) {
            local.wrapUp();
            return;
        }
        if (phase != Phase.CHOOSE && phase != Phase.WALK) return;
        ops.cancel();
        stopShort();
    }

    /** The table taken up and not brought in is the job's: the next body to work near it follows it on. */
    @Override public void cancel() {
        if (phase == Phase.COLLECT) collect.cancel();
        super.cancel();
    }

    private void choose(long tick) {
        var recipe = pack.recipes().get(step.recipeId());
        if (recipe.consume(ops.body.inventory().counts(), step.times()) == null) {
            fail("missing_craft_input");
            return;
        }
        if (recipe.station() == Recipe.Station.INVENTORY) {
            craft(tick);
            return;
        }
        table = supply.station(recipe.station()).orElse(null);
        if ((table == null || ops.body.pose().distanceTo(table) > 8) && ops.body.inventory().has("minecraft:crafting_table", 1)) {
            phase = Phase.PLACE_LOCAL;
            local = GatherStation.local(ops, supply, pack, "minecraft:crafting_table", rules);
            local.tick(tick);
        } else if (table == null) {
            fail("station_missing");
        } else {
            phase = Phase.WALK;
            ops.walk(tick, Goal.reachToUse(table).within(3.5), table, rules.withPurpose(WalkPurpose.CRAFT));
        }
    }

    /** What the craft under way will put in the inventory when it lands: the item and the count; empty until it starts. */
    Optional<Map.Entry<String, Integer>> making() {
        return phase == Phase.CRAFT ? Optional.of(Map.entry(step.result(), step.times() * step.resultCount())) : Optional.empty();
    }

    private void craft(long tick) {
        phase = Phase.CRAFT;
        before = ops.body.inventory().count(step.result());
        ops.start(tick, "craft", table, () -> ops.body.craft(step.recipeId(), step.times(), table));
    }

    private void endCraft() {
        if (craftFailure == null) done();
        else fail(craftFailure);
    }
}
