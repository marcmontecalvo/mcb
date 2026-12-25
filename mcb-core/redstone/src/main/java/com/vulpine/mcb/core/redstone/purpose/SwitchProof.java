package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Uses switches and waits for what they set off to come to rest. */
abstract class SwitchProof extends Proof {
    /** A stone button stays in for 20 ticks and a wooden one for 30; what still moves after the longest wait does not stop. */
    private static final int STILL = 45, LONGEST = 240;

    protected final List<Cell> switches;
    /** What is watched to tell whether anything still moves. */
    private final List<Cell> cells;
    private List<String> last = List.of();
    private int still;
    /** Something other than the switch in hand changed since it was used. */
    private boolean moved;
    private Cell hand;
    /** What changed last. */
    protected Cell latest;

    SwitchProof(WorldView world, List<Cell> switches, List<Cell> cells) {
        super(world);
        this.switches = List.copyOf(switches);
        this.cells = List.copyOf(cells);
    }

    @Override
    protected void see() {
        List<String> now = new ArrayList<>(cells.size());
        for (Cell c : cells) now.add(String.valueOf(world.state(c)));
        if (now.equals(last)) {
            still++;
            return;
        }
        if (last.isEmpty()) { // the first look is no change
            last = now;
            return;
        }
        for (int i = 0; i < last.size(); i++) {
            if (now.get(i).equals(last.get(i)) || cells.get(i).equals(hand)) continue;
            moved = true;
            latest = cells.get(i);
        }
        last = now;
        still = 0;
        changed();
    }

    /** Something watched is not as it was. */
    protected void changed() {
    }

    protected final void use(Cell at, Runnable rested) {
        // as things are before the click, which may change them at once
        hand = at;
        see();
        moved = false;
        ask(Act.USE, at, Map.of(), inside -> {
            still = 0;
            watch(LONGEST, () -> still >= STILL, rested);
        });
    }

    protected final boolean moved() {
        return moved;
    }

    /** It stays as it was put; a button comes back by itself. */
    protected final boolean lever(Cell c) {
        return "minecraft:lever".equals(BlockState.name(String.valueOf(world.state(c))));
    }
}
