package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;

/** Empties the hopper by which a machine tells that it has made enough, and sees whether it runs until that is full again. */
final class RefillProof extends SwitchProof {
    /** The longest until it has started, and until the hopper is full again. */
    private static final int STARTS = 600, FILLS = 6_000;
    /** Quiet for that long, it has stopped. */
    private static final int STOPPED = 200;

    private final Cell gauge;
    private final String item;
    private int had, quiet;
    private boolean ran;

    /** @param pistons what moves while it runs */
    RefillProof(WorldView world, List<Cell> pistons, Cell gauge, String item) {
        super(world, List.of(), pistons);
        this.gauge = gauge;
        this.item = item;
    }

    @Override
    protected void see() {
        quiet++;
        super.see();
    }

    @Override
    protected void changed() {
        ran = true;
        quiet = 0;
    }

    @Override
    protected void begin() {
        // one that has just been built may still run
        watch(FILLS / 2, () -> quiet >= STOPPED, () -> ask(Act.LOOK, gauge, Map.of(), inside -> {
            had = count(inside).getOrDefault(item, 0);
            if (had > 0 && quiet < STOPPED) {
                end(Verdict.FAILS, "it does not stop, though " + had + " " + said(item) + " are in its hopper: the piston at " + latest.text() + " still moves");
                return;
            }
            if (had == 0) {
                end(ran ? Verdict.FAILS : Verdict.UNSURE, "its hopper at " + gauge.text() + " is empty and stays so");
                return;
            }
            ran = false;
            ask(Act.TAKE, gauge, Map.of(item, had), left -> watch(STARTS, () -> ran, this::started));
        }));
    }

    private void started() {
        if (!ran) {
            end(Verdict.FAILS, "its hopper at " + gauge.text() + " was emptied, and it does not start");
            return;
        }
        watch(FILLS, () -> quiet >= STOPPED, () -> ask(Act.LOOK, gauge, Map.of(), inside -> {
            int has = count(inside).getOrDefault(item, 0);
            boolean full = has * 4 >= had * 3;
            if (full && quiet >= STOPPED) end(Verdict.WORKS, "with its hopper emptied it ran until " + has + " " + said(item) + " were in it again, and stopped");
            else end(Verdict.FAILS, "it ran, and " + has + " " + said(item) + " are in its hopper where " + had + " were" + (quiet >= STOPPED ? "" : "; it does not stop: the piston at " + latest.text() + " still moves"));
        }));
    }
}
