package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/**
 * The chests, barrels and shulker boxes that stand round a build, as somebody looking about sees them. A host gives a job
 * one only when the player who ordered the build said that the materials are in the chests here: nobody else's chests
 * are opened without a word.
 */
@FunctionalInterface
public interface ChestView {
    /** A build nobody pointed at any chests for. */
    ChestView NONE = (site, blocks) -> List.of();

    /** Those within {@code blocks} (straight line) of {@code site}, in it too, that are loaded. Every block of a double chest counts. */
    List<Cell> near(Box site, int blocks);
}
