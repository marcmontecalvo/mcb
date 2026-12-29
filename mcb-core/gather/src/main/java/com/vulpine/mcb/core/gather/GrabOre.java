package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.Cell;
import java.util.Optional;
import java.util.function.IntConsumer;

/**
 * Mines out a vein the body came by, a short piece of its own amid other work. However it ends the work it came
 * between goes on, so it is never a failure of that: the vein is then left.
 */
final class GrabOre extends WorkTask {
    private final MineBlocks mining;
    private final String item;
    private final IntConsumer end;
    private final int before;

    /** @param end told how many of the item it brought in */
    GrabOre(GatherOps ops, MineBlocks mining, String item, IntConsumer end) {
        super(ops);
        this.mining = mining;
        this.item = item;
        this.end = end;
        before = ops.body.inventory().count(item);
    }

    @Override void advance(long tick) {
        if (mining.tick(tick) == Status.RUNNING) return;
        ended();
        done();
    }

    /** A vein begun is mined out whatever becomes of the wants; one it only walks to is left. */
    @Override void wrapUp() {
        if (walking() && ops.body.inventory().count(item) == before) mining.wrapUp();
    }

    @Override boolean keepsSeat() { return true; }

    @Override Optional<Cell> aim() { return mining.aim(); }

    @Override public void cancel() {
        mining.cancel();
        ended();
        super.cancel();
    }

    private boolean told;

    private void ended() {
        if (told) return;
        told = true;
        end.accept(Math.max(0, ops.body.inventory().count(item) - before));
    }
}
