package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;

/** Makes the rails of a world without the game turn as the game turns them. Listens to the world and sets what turned. */
public final class TurningRails implements WorldChanges {
    private final WorldView world;
    private final BiConsumer<Cell, String> set;
    private final RailBed bed = new RailBed();
    private final Map<Cell, String> kinds = new TreeMap<>();
    private boolean turning;

    public TurningRails(WorldView world, BiConsumer<Cell, String> set) {
        this.world = world;
        this.set = set;
    }

    @Override
    public void onChange(Cell cell, String before, String after) {
        if (turning) return;
        boolean was = kinds.containsKey(cell), is = RailBed.rail(after);
        if (was && !is) {
            kinds.remove(cell);
            bed.lift(cell);
        } else if (is && !was) {
            kinds.put(cell, after);
            // nobody chooses the shape: it follows from where the player looks
            bed.lay(cell, after, String.valueOf(BlockState.property(after, "shape")).equals(RailBed.EW) ? RailBed.EW : RailBed.NS);
        } else {
            return;
        }
        turning = true;
        try {
            for (Cell c : kinds.keySet()) {
                String now = world.state(c), turned = BlockState.parse(now).with("shape", bed.shape(c)).toString();
                if (!turned.equals(now)) set.accept(c, turned);
            }
        } finally {
            turning = false;
        }
    }
}
