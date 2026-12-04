package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;

/**
 * Where a builder goes for a material its crew's chests and teammates cannot give it: the host's way of gathering it
 * (a gather run over a deposit or a tree). The errand runs on the body that is short, so the body is the builder's own
 * and comes back to the build with what it got in its inventory. It ends DONE when it brought something home and FAILED
 * with a reason code ({@link Task#reason}) when there was nothing to be had.
 */
@FunctionalInterface
public interface Restock {
    /**
     * @param items          what the build lacks, by item
     * @param protectedCells cells the gather must never break (the house and what the job protects)
     * @param keep           the items the build still has to place: the gather never gives these away
     */
    Task errand(Body body, Map<String, Integer> items, Set<Cell> protectedCells, Set<String> keep);
}
