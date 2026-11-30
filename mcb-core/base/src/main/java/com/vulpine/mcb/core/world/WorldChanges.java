package com.vulpine.mcb.core.world;

/**
 * Every block change in a watched box, reported within one tick whoever made it (a bot, a
 * human, water, gravity). States are canonical; {@code oldState} is null for a cell that was
 * not loaded.
 */
@FunctionalInterface
public interface WorldChanges {
    void onChange(Cell c, String oldState, String newState);
}
