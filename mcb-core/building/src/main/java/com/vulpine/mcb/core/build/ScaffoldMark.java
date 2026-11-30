package com.vulpine.mcb.core.build;

/**
 * A temporary block on the board: who put it up, what stands there and when. Any worker may stand
 * on it or take it down; the owner is for reporting and cleanup order, never a lock.
 */
public record ScaffoldMark(String owner, String state, long tick) {}
