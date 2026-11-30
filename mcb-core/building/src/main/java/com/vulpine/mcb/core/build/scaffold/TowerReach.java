package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/** Can a body standing at a tower's top reach the target? The caller owns standing-spot and reach maths. */
@FunctionalInterface
public interface TowerReach {
    /**
     * Score of standing with feet at {@code foot} on top of {@code cells}: 0 or less cannot reach,
     * 1 reaches but unsoundly, 2 or more is a sound stance (no taller tower at this column helps).
     */
    int score(Cell foot, List<Cell> cells);
}
