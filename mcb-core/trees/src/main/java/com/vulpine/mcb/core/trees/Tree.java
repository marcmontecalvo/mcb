package com.vulpine.mcb.core.trees;

import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One tree: its base (the bottom trunk log, standing on ground), the vertical trunk from the base up, the other
 * connected logs, and the canopy leaves. The felling method cuts it whole or not at all.
 */
public record Tree(Cell base, List<Cell> trunk, List<Cell> branches, Set<Cell> leaves) {
    private static final Comparator<Cell> BOTTOM_UP =
        Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z);

    /** What a body that takes the tree down holds, in whatever job: one body to a tree. */
    public ClaimKey claim() {
        return ClaimKey.tree(base);
    }

    /** Trunk and branch logs together. */
    public Set<Cell> allLogs() {
        Set<Cell> all = new LinkedHashSet<>(trunk);
        all.addAll(branches);
        return all;
    }

    /** The logs still standing in the live world, lowest first (ties by x, z): the order they are broken in. */
    public List<Cell> logsBottomUp(WorldView world) {
        List<Cell> standing = new ArrayList<>();
        for (Cell p : allLogs()) if (Trees.isLog(world.state(p))) standing.add(p);
        standing.sort(BOTTOM_UP);
        return standing;
    }
}
