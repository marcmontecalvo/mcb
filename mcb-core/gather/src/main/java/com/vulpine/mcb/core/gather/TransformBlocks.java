package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class TransformBlocks extends WorkTask {
    private enum Phase { CHOOSE, WALK, PLACE, USE, BREAK, COLLECT }
    private final GatherStep.Transform step;
    private final JobContext context;
    private final SupplyLedger supply;
    private final ToolPolicy tools;
    private final WalkRules rules;
    private final Set<Cell> tried = new HashSet<>();
    private Cell cell;
    private Phase phase = Phase.CHOOSE;
    private CollectDrops collect;
    private boolean last;

    TransformBlocks(GatherOps ops, GatherStep.Transform step, JobContext context, SupplyLedger supply,
                    ToolPolicy tools, WalkRules rules) {
        super(ops);
        this.step = step;
        this.context = context;
        this.supply = supply;
        this.tools = tools;
        this.rules = rules;
    }

    @Override void advance(long tick) {
        if (phase == Phase.CHOOSE) {
            choose(tick);
            return;
        }
        if (phase == Phase.COLLECT) {
            if (collect.tick(tick) != Status.RUNNING) done();
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        if (!result.ok()) {
            // A spot that cannot be reached or built on is not the only one; what stands there already is.
            if (phase == Phase.WALK && Action.hindered(result.reason())) {
                // Not the spot's fault: it stays a candidate and the walk to it is asked again later.
                ops.board.release(ClaimKey.station(cell));
                defer(result.reason());
            } else if (phase == Phase.WALK || phase == Phase.PLACE) {
                tried.add(cell);
                ops.board.release(ClaimKey.station(cell));
                choose(tick);
            } else {
                fail(result.reason());
            }
            return;
        }
        switch (phase) {
            case WALK -> {
                phase = Phase.PLACE;
                ops.start(tick, "place_transform", cell, () -> ops.body.placeBlock(cell, step.input()));
            }
            case PLACE -> {
                String tool = tools.lowest(step.toolKind(), 0, ops.body.inventory());
                if (tool == null) fail("missing_tool");
                else {
                    phase = Phase.USE;
                    ops.start(tick, "use_transform", cell, () -> ops.body.useBlock(cell, tool));
                }
            }
            case USE -> {
                phase = Phase.BREAK;
                ops.start(tick, "break_transform", cell, () -> ops.body.breakBlock(cell));
            }
            case BREAK -> {
                phase = Phase.COLLECT;
                collect = CollectDrops.from(ops, context.drops(), List.of(step.output()), cell, tick, false, rules);
            }
            default -> throw new IllegalStateException("unexpected transform phase " + phase);
        }
    }

    /**
     * Before the input block is placed it stops, and no other spot is looked for. Once it is placed, finishing is the
     * clean point: it is used, broken, and its output collected, so no block of ours is left standing in the world.
     */
    @Override void wrapUp() {
        last = true;
        if (phase != Phase.WALK) return;
        ops.cancel();
        ops.board.release(ClaimKey.station(cell));
        phase = Phase.CHOOSE;
    }

    /** What its break gave and was not brought in is the job's: the next body to work near it follows it on. */
    @Override public void cancel() {
        if (phase == Phase.COLLECT) collect.cancel();
        super.cancel();
    }

    private void choose(long tick) {
        if (last) {
            stopShort();
            return;
        }
        if (!ops.body.inventory().has(step.input(), 1) || tools.lowest(step.toolKind(), 0, ops.body.inventory()) == null) {
            fail("missing_transform_input");
            return;
        }
        cell = GatherStation.claimSpot(ops, supply, tried, tick).orElse(null);
        if (cell == null) fail("no_free_spot");
        else {
            phase = Phase.WALK;
            ops.walk(tick, Goal.reachToPlace(cell, step.input()), cell, rules.withPurpose(WalkPurpose.GATHER));
        }
    }
}
