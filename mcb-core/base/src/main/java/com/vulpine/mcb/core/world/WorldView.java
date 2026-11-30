package com.vulpine.mcb.core.world;

/**
 * The live world. There is no per-bot memory and no own-edit overlay: every decision re-reads
 * the cell here.
 */
@FunctionalInterface
public interface WorldView {
    /**
     * The canonical blockstate ({@link BlockState#canonical}: namespaced, properties sorted by
     * name, {@code minecraft:air} for air), or {@code null} when the cell is not loaded.
     */
    String state(Cell c);
}
