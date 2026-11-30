package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The breaks and Uses of next_actions over the board (build_plan.py 1187-1249), without the body terms. */
final class BreakRules {
    private static final int[][] NEIGHBOURS = {{0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, -1, 0}};

    record Breaks(List<BreakCell> breaks, Set<Cell> sealedBlockers) {}

    private BreakRules() {}

    /**
     * Wrong blocks in template cells, never the job's own scaffolds, except a scaffold the build is about
     * to close in: one under a ceiling with a cell still to place below it, or one in template air the
     * finished shell seals (run 20261120T175636584118Z: dirt at (-12, 75, 63) under the roof ridge). The
     * cells it stands on or beside wait until it is gone.
     */
    static Breaks breaks(BuildBoard board, CellFacts facts, Set<Cell> deferred, Set<Cell> scaffolds) {
        WorldView world = board.world();
        BitSet bits = board.indices(Verdict.BREAK);
        boolean scaffoldInTemplate = false;
        for (int i = bits.nextSetBit(0); i >= 0 && !scaffoldInTemplate; i = bits.nextSetBit(i + 1)) {
            scaffoldInTemplate = scaffolds.contains(board.cell(i));
        }
        Set<Cell> cavities = scaffoldInTemplate ? facts.sealedAir() : Set.of();
        Set<Cell> footholds = new HashSet<>();
        Set<Cell> blockers = new HashSet<>();
        if (scaffoldInTemplate) {
            for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
                Cell p = board.cell(i);
                if (!scaffolds.contains(p) || deferred.contains(p)) continue;
                boolean roofed = !States.isScaffolding(world.state(p))
                    && States.isSolid(world.state(p.offset(0, 1, 0)), board.facts())
                    && board.verdict(p.offset(0, -1, 0)) == Verdict.PLACE;
                boolean sealed = cavities.contains(p) && anyNeighbourToPlace(board, p);
                if (!roofed && !sealed) continue;
                footholds.add(p);
                blockers.add(p.offset(0, -1, 0));
                if (cavities.contains(p)) for (int[] v : NEIGHBOURS) blockers.add(p.offset(v[0], v[1], v[2]));
            }
        }
        List<BreakCell> out = new ArrayList<>();
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
            Cell p = board.cell(i);
            boolean foothold = footholds.contains(p);
            if ((scaffolds.contains(p) && !foothold) || deferred.contains(p)) continue;
            String s = world.state(p);
            // A leaf where the template wants air goes last: the tree's trunk comes down first.
            out.add(new BreakCell(p, s != null && s.contains("_leaves") && facts.airTarget[i], foothold));
        }
        out.sort(Comparator.comparing(BreakCell::canopyLeaf).thenComparingInt(b -> b.cell().y())
            .thenComparingInt(b -> b.cell().x()).thenComparingInt(b -> b.cell().z()));
        return new Breaks(out, blockers);
    }

    private static boolean anyNeighbourToPlace(BuildBoard board, Cell p) {
        for (int[] v : NEIGHBOURS) if (board.verdict(p.offset(v[0], v[1], v[2])) == Verdict.PLACE) return true;
        return false;
    }

    /** Cells a Use fixes, sorted y, x, z; a tool kind is resolved against the stock (build_plan.py 1234-1249). */
    static List<UseCell> uses(BuildBoard board, Set<Cell> deferred, Stock stock) {
        BitSet bits = board.indices(Verdict.USE);
        List<UseCell> out = new ArrayList<>();
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
            Cell p = board.cell(i);
            String now = board.world().state(p);
            if (deferred.contains(p) || now == null) continue; // unloaded since the board's last report
            String item = States.useItem(board.target(i), now).item();
            if (item != null && item.startsWith("#")) {
                String kind = item.substring(1);
                String held = stock.tool(kind);
                out.add(held == null ? new UseCell(p, null, "minecraft:wooden_" + kind) : new UseCell(p, held, null));
            } else {
                out.add(new UseCell(p, item, null));
            }
        }
        out.sort(Comparator.comparingInt((UseCell u) -> u.cell().y()).thenComparingInt(u -> u.cell().x())
            .thenComparingInt(u -> u.cell().z()));
        return out;
    }
}
