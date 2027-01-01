package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.tend.Machines;
import com.vulpine.mcb.core.tend.Frost;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
        for (int i = scaffolds.isEmpty() ? -1 : bits.nextSetBit(0); i >= 0 && !scaffoldInTemplate; i = bits.nextSetBit(i + 1)) {
            scaffoldInTemplate = scaffolds.contains(board.cell(i));
        }
        Set<Cell> cavities = scaffoldInTemplate ? facts.sealedAir() : Set.of();
        Set<Cell> footholds = new HashSet<>();
        Set<Cell> blockers = new HashSet<>();
        if (scaffoldInTemplate) {
            for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
                Cell p = board.cell(i);
                if (!scaffolds.contains(p)) continue;
                boolean roofed = !States.isScaffolding(world.state(p))
                    && States.isSolid(world.state(p.offset(0, 1, 0)), board.facts())
                    && board.verdict(p.offset(0, -1, 0)) == Verdict.PLACE;
                boolean sealed = cavities.contains(p) && anyNeighbourToPlace(board, p);
                // left on somebody's way where a block of the build belongs: on a wide site the clean-up is days away, and a machine waits for its part
                boolean instead = board.wide() && !facts.airTarget(i) && !holdsOn(board, p);
                if (!roofed && !sealed && !instead || holdsUp(board, p)) continue;
                footholds.add(p);
                if (!roofed && !sealed) {
                    blockers.add(p.offset(0, 1, 0)); // closed in it would stay there
                    continue;
                }
                blockers.add(p.offset(0, -1, 0));
                if (cavities.contains(p)) for (int[] v : NEIGHBOURS) blockers.add(p.offset(v[0], v[1], v[2]));
            }
        }
        Cell[] open = new Cell[bits.cardinality()];
        int n = 0, x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
        long[] keys = new long[open.length];
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
            Cell p = board.cell(i);
            if (!scaffolds.isEmpty() && scaffolds.contains(p) && !footholds.contains(p) || deferred.contains(p)) continue;
            String s = world.state(p);
            if (s != null && s.startsWith("minecraft:brittle_ice") && Frost.source(p, world::state) != null) continue; // its water first ({@link #uses})
            // A leaf where the template wants air goes last: the tree's trunk comes down first.
            keys[n] = s != null && s.contains("_leaves") && facts.airTarget(i) ? 1 : 0;
            open[n++] = p;
            x0 = Math.min(x0, p.x());
            y0 = Math.min(y0, p.y());
            z0 = Math.min(z0, p.z());
        }
        // Canopy leaves last (1 bit), then y (12), x and z (25 each): a cellar dug in a hill is sixty thousand cells, and
        // numbers sort many times faster than those.
        for (int k = 0; k < n; k++) {
            Cell p = open[k];
            keys[k] = keys[k] << 62 | (long) (p.y() - y0) << 50 | (long) (p.x() - x0) << 25 | p.z() - z0;
        }
        Arrays.sort(keys, 0, n);
        List<BreakCell> out = new ArrayList<>(n);
        int low = (1 << 25) - 1;
        for (int k = 0; k < n; k++) {
            Cell p = new Cell(x0 + ((int) (keys[k] >> 25) & low), y0 + ((int) (keys[k] >> 50) & 0xFFF), z0 + ((int) keys[k] & low));
            out.add(new BreakCell(p, keys[k] >> 62 != 0, footholds.contains(p)));
        }
        return new Breaks(out, blockers);
    }

    /** Something beside it or under it is still to go in, and has nothing else to be put against: a rod under its lantern. */
    private static boolean holdsOn(BuildBoard board, Cell p) {
        for (int[] v : NEIGHBOURS) {
            Cell n = p.offset(v[0], v[1], v[2]);
            if (v[1] <= 0 && board.verdict(n) == Verdict.PLACE && !heldElsewhere(board, n, p)) return true;
        }
        return false;
    }

    private static boolean heldElsewhere(BuildBoard board, Cell n, Cell scaffold) {
        for (int[] v : NEIGHBOURS) {
            Cell by = n.offset(v[0], v[1], v[2]);
            String state = board.world().state(by);
            if (!by.equals(scaffold) && !States.isScaffolding(state) && States.isSolid(state, board.facts())) return true;
        }
        return false;
    }

    /** A block that stands up (a lamp, a log) is still to go in on top of this scaffolding, or under this block: it hangs on nothing else. */
    private static boolean holdsUp(BuildBoard board, Cell p) {
        Cell under = p.offset(0, -1, 0);
        if ((board.wide() || !States.isScaffolding(board.world().state(p))) && board.verdict(under) == Verdict.PLACE
            && "y".equals(BlockState.property(board.target(board.index(under)), "axis"))) return true;
        Cell c = p.offset(0, 1, 0);
        while (States.isScaffolding(board.world().state(c))) c = c.offset(0, 1, 0);
        return !c.equals(p) && board.verdict(c) == Verdict.PLACE && "y".equals(BlockState.property(board.target(board.index(c)), "axis"));
    }

    /**
     * Water that runs beside blue ice where a block is to go freezes there as often as the ice is taken out: a bot broke two cells of it by turns for an
     * hour (live base, December 31). Its source is taken up with a bucket, and poured again when the block is in.
     */
    private static void thaw(BuildBoard board, Set<Cell> deferred, Stock stock, List<UseCell> out) {
        BitSet bits = board.indices(Verdict.BREAK);
        Set<Cell> sources = new HashSet<>();
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
            String now = board.world().state(board.cell(i));
            if (now == null || !now.startsWith("minecraft:brittle_ice")) continue;
            Cell source = Frost.source(board.cell(i), board.world()::state);
            if (source == null || deferred.contains(source) || !sources.add(source)) continue;
            out.add(stock.count(PourRules.BUCKET) > 0 ? new UseCell(source, PourRules.BUCKET, null) : new UseCell(source, null, PourRules.BUCKET));
        }
    }

    private static boolean anyNeighbourToPlace(BuildBoard board, Cell p) {
        for (int[] v : NEIGHBOURS) if (board.verdict(p.offset(v[0], v[1], v[2])) == Verdict.PLACE) return true;
        return false;
    }

    private static boolean lever(BuildBoard board, UseCell use) {
        return BlockState.name(board.target(board.index(use.cell()))).equals("minecraft:lever");
    }

    private static boolean workLeft(BuildBoard board, Set<Cell> deferred) {
        for (Verdict v : List.of(Verdict.BREAK, Verdict.PLACE, Verdict.POUR, Verdict.TEND)) {
            BitSet left = board.indices(v);
            for (int i = left.nextSetBit(0); i >= 0; i = left.nextSetBit(i + 1)) {
                if (!deferred.contains(board.cell(i)) && !Machines.tnt(board.target(i))) return true; // TNT waits for the levers
            }
        }
        return false;
    }

    /**
     * Cells a Use fixes, sorted y, x, z; a tool kind is resolved against the stock (build_plan.py 1234-1249). Levers are
     * thrown when nothing else is left that somebody can do: a circuit that runs moves what is still being built.
     */
    static List<UseCell> uses(BuildBoard board, Set<Cell> deferred, Stock stock) {
        BitSet bits = board.indices(Verdict.USE);
        List<UseCell> out = new ArrayList<>();
        Map<String, Optional<String>> tools = new HashMap<>();
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
            Cell p = board.cell(i);
            String now = board.world().state(p);
            if (deferred.contains(p) || now == null) continue; // unloaded since the board's last report
            String item = States.useItem(board.target(i), now).item();
            if (item != null && item.startsWith("#")) {
                String kind = item.substring(1);
                String held = tools.computeIfAbsent(kind, k -> Optional.ofNullable(stock.tool(k))).orElse(null);
                out.add(held == null ? new UseCell(p, null, "minecraft:wooden_" + kind) : new UseCell(p, held, null));
            } else {
                out.add(new UseCell(p, item, null));
            }
        }
        thaw(board, deferred, stock, out);
        if (out.stream().anyMatch(u -> !lever(board, u)) || workLeft(board, deferred)) out.removeIf(u -> lever(board, u));
        out.sort(Comparator.comparingInt((UseCell u) -> u.cell().y()).thenComparingInt(u -> u.cell().x())
            .thenComparingInt(u -> u.cell().z()));
        return out;
    }
}
