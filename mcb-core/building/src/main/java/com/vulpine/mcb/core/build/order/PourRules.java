package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildTask;
import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.order.PourCell.Status;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * The order water and lava go in. Wet template cells that touch are one basin: it is poured once its floor and walls
 * stand, bottom layer first, and water cells between two sources are left to fill by themselves. Two buckets are
 * enough for any amount of water when the template has a cell that refills from two neighbours (a spot): those two
 * neighbours are poured first and the empty buckets are filled there from then on.
 *
 * <p>The basins never change, so they are worked out once per job; {@link #plan} keeps nothing between calls.
 */
final class PourRules {
    static final String BUCKET = BuildTask.BUCKET, WATER_BUCKET = "minecraft:water_bucket", LAVA_BUCKET = "minecraft:lava_bucket";
    /** Two sources beside a cell make it a source. */
    private static final int PAIR = 2;
    private static final int[][] ACROSS = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final int[] NONE = {};
    /** Plants that stand on the water or beside it: they wait for it, so it cannot wait for them. */
    private static final Set<String> AFTER_WATER = Set.of("minecraft:lily_pad", "minecraft:sugar_cane");

    /**
     * @param pours every cell that lacks its fluid, basin by basin from the bottom up
     * @param scoops sources to fill an empty bucket at now: they fill again at once, no two of them side by side
     * @param bill  the full buckets, and the plants of cells still dry, that the job has to have
     */
    record Pours(List<PourCell> pours, List<Cell> scoops, Map<String, Integer> bill) {
        static final Pours NOTHING = new Pours(List.of(), List.of(), Map.of());
    }

    private final BuildBoard board;
    private final CellFacts facts;
    /** Template indices of the wet cells by basin, then layer; basin b's are from {@code start[b]} to {@code start[b + 1]}. */
    private final int[] wet, start;
    private final boolean[] lava;
    /** The cells that keep each basin in. */
    private final int[][] walls;
    /** Basins that the finished build closes in on every side: they are filled before their lid goes on. */
    private final boolean[] closed;
    /** Per basin the cells that can become an endless source, bottom up. */
    private final int[][] spots;

    /** The next endless source to make: the two neighbours that make it, {@code cost} buckets from now. */
    private record Spot(int basin, int y, int[] pair, boolean sealed, int cost) {}

    PourRules(BuildBoard board, CellFacts facts) {
        this.board = board;
        this.facts = facts;
        int[] cells = IntStream.range(0, board.size())
            .filter(i -> !facts.airTarget(i) && States.isWet(board.target(i))).toArray();
        Map<Integer, Integer> basinOf = new HashMap<>();
        List<int[]> basins = new ArrayList<>();
        for (int i : cells) if (!basinOf.containsKey(i)) basins.add(flood(i, basins.size(), basinOf));
        wet = basins.stream().flatMapToInt(Arrays::stream).toArray();
        start = new int[basins.size() + 1];
        lava = new boolean[basins.size()];
        walls = new int[basins.size()][];
        closed = new boolean[basins.size()];
        spots = new int[basins.size()][];
        for (int b = 0; b < basins.size(); b++) {
            int[] basin = basins.get(b);
            start[b + 1] = start[b] + basin.length;
            lava[b] = isLava(basin[0]);
            walls[b] = wallsOf(basin);
            closed[b] = Arrays.stream(basin).allMatch(this::closedIn);
            spots[b] = lava[b] ? NONE : Arrays.stream(basin).filter(this::canRefill).toArray();
        }
    }

    /** @param anyway cells that are poured although two sources beside them should fill them: they did not */
    Pours plan(Stock stock, Set<Cell> deferred, Set<Cell> givenUp, Set<Cell> anyway) {
        if (wet.length == 0) return Pours.NOTHING;
        Map<String, Integer> bill = new LinkedHashMap<>();
        int water = 0, lavaCells = 0;
        for (int i : wet) {
            Verdict v = board.verdictAt(i);
            String target = board.target(i);
            boolean pour = v == Verdict.POUR;
            if (!pour && !(v == Verdict.PLACE && States.isWaterlogged(target))) continue;
            if (pour && isPlant(i)) facts.cost(i).forEach((item, n) -> bill.merge(item, n, Integer::sum));
            if (isLava(i)) lavaCells++;
            else water++;
        }
        if (water + lavaCells == 0) return Pours.NOTHING;

        boolean[] sealed = new boolean[walls.length];
        for (int b = 0; b < walls.length; b++) sealed[b] = sealed(b, givenUp);
        List<Cell> wells = water == 0 ? List.of() : wells(Math.max(1, stock.count(BUCKET)), deferred);
        Spot spot = water == 0 || !wells.isEmpty() ? null : spot(sealed, deferred, anyway);
        // out of reach for now is still the source to make: the bill stays, and the buckets are kept for it
        if (spot == null && water > 0 && wells.isEmpty() && !deferred.isEmpty()) spot = spot(sealed, Set.of(), anyway);
        int needed = !wells.isEmpty() ? Math.min(water, PAIR) : spot != null ? Math.min(water, spot.cost) : water;
        if (!wells.isEmpty()) {
            // an empty bucket is a full one a scoop later
            needed -= Math.min(stock.count(BUCKET), Math.max(0, needed - stock.count(WATER_BUCKET)));
        }
        if (needed > 0) bill.put(WATER_BUCKET, needed);
        // the empties fetch the rest from that source: on the bill, nobody puts them away as of no use
        int empties = wells.isEmpty() && spot == null ? 0 : Math.min(stock.count(BUCKET), Math.max(0, water - stock.count(WATER_BUCKET)));
        if (empties > 0) bill.put(BUCKET, empties);
        if (lavaCells > 0) bill.put(LAVA_BUCKET, lavaCells);

        boolean sourceFirst = spot != null && stock.count(WATER_BUCKET) < water;
        List<PourCell> pours = new ArrayList<>();
        for (int b = 0; b < walls.length; b++) pour(b, sealed[b], stock, deferred, givenUp, anyway, sourceFirst ? spot : null, pours);
        long dry = pours.stream().filter(p -> p.item().equals(WATER_BUCKET)
            && (p.status() == Status.READY || p.status() == Status.NO_BUCKET)).count();
        long scoops = Math.min(stock.count(BUCKET), Math.max(0, dry - stock.count(WATER_BUCKET)));
        return new Pours(pours, wells.stream().limit(scoops).toList(), bill);
    }

    private void pour(int b, boolean sealed, Stock stock, Set<Cell> deferred, Set<Cell> givenUp, Set<Cell> anyway, Spot first, List<PourCell> out) {
        boolean bucket = stock.count(lava[b] ? LAVA_BUCKET : WATER_BUCKET) > 0;
        // what grows on the bottom goes in while the water is shallow: from the rim of a full pool it is out of reach
        int layer = lowestToPlant(b, stock, deferred, givenUp);
        for (int k = start[b]; k < start[b + 1]; k++) {
            int i = wet[k];
            if (board.verdictAt(i) != Verdict.POUR) continue;
            Cell c = board.cell(i);
            Status status;
            if (deferred.contains(c)) status = Status.DEFERRED;
            else if (!anyway.contains(c) && fills(i)) status = Status.FILLS;
            else {
                layer = Math.min(layer, c.y());
                if (!sealed) status = Status.WALLS;
                else if (c.y() > layer) status = Status.LOWER;
                else if (first != null && !lava[b] && !leadsTo(first, b, i, c.y())) status = Status.SOURCE_FIRST;
                else status = bucket ? Status.READY : Status.NO_BUCKET;
            }
            out.add(new PourCell(c, States.bucketFor(board.target(i)), facts.zone(i), status));
        }
    }

    /** The lowest layer with a plant that can go into its water now. */
    private int lowestToPlant(int b, Stock stock, Set<Cell> deferred, Set<Cell> givenUp) {
        for (int k = start[b]; k < start[b + 1]; k++) {
            int i = wet[k];
            Cell c = board.cell(i);
            if (board.verdictAt(i) == Verdict.PLACE && isPlant(i) && facts.item(i) != null && stock.count(facts.item(i).item()) > 0
                && !deferred.contains(c) && !givenUp.contains(c)) return c.y();
        }
        return Integer.MAX_VALUE;
    }

    private static boolean leadsTo(Spot spot, int basin, int i, int y) {
        return basin == spot.basin && (y < spot.y || i == spot.pair[0] || i == spot.pair[1]);
    }

    private boolean sealed(int b, Set<Cell> givenUp) {
        for (int i : walls[b]) {
            switch (board.verdictAt(i)) {
                case OK, POUR, USE, TEND -> { }
                default -> {
                    if (!givenUp.contains(board.cell(i))) return false;
                }
            }
        }
        return true;
    }

    /** Two still sources beside an open water cell over something that holds it: vanilla makes it a source. */
    private boolean fills(int i) {
        return isOpenWater(i) && liveSourcesBeside(i) >= PAIR && holdsWaterNow(i);
    }

    /**
     * Up to {@code most} sources that fill again at once when scooped, the highest first: the top of the water is what
     * a body at the rim reaches. One that nobody reaches for now leaves its turn to the others, unless there are none.
     */
    private List<Cell> wells(int most, Set<Cell> deferred) {
        List<Cell> all = new ArrayList<>();
        for (int[] basin : spots) {
            for (int i : basin) {
                if (!isLiveSource(i) || liveSourcesBeside(i) < PAIR || !holdsWaterNow(i)) continue;
                Cell c = board.cell(i);
                if (!isWaterSource(board.world().state(c.offset(0, 1, 0)))) all.add(c); // a bucket takes the one on top
            }
        }
        all.sort(Comparator.comparing((Cell c) -> deferred.contains(c)).thenComparing(Comparator.comparingInt(Cell::y).reversed()));
        List<Cell> wells = new ArrayList<>();
        for (Cell c : all) {
            if (deferred.contains(c) && !wells.isEmpty()) break;
            if (wells.stream().noneMatch(w -> w.distanceSquared(c) <= PAIR)) wells.add(c);
            if (wells.size() == most) break;
        }
        return wells;
    }

    /** The cheapest spot to make, in a basin that holds water before one that does not yet; null when there is none. */
    private Spot spot(boolean[] sealed, Set<Cell> deferred, Set<Cell> anyway) {
        Spot best = null;
        for (int b = 0; b < spots.length; b++) {
            Spot s = spotIn(b, sealed[b], deferred, anyway);
            if (s != null && (best == null || (s.sealed && !best.sealed) || (s.sealed == best.sealed && s.cost < best.cost))) best = s;
        }
        return best;
    }

    /** The cheapest in this basin, the lowest of those: with one source of a pair poured, the last bucket makes the other. */
    private Spot spotIn(int b, boolean sealed, Set<Cell> deferred, Set<Cell> anyway) {
        Spot best = null;
        int k = start[b], under = 0; // buckets that go into the layers below
        for (int i : spots[b]) {
            int y = board.cell(i).y();
            for (; k < start[b + 1] && board.cell(wet[k]).y() < y; k++) {
                if (board.verdictAt(wet[k]) == Verdict.POUR && !deferred.contains(board.cell(wet[k])) && !fills(wet[k])) under++;
            }
            if (best != null && under >= best.cost) return best;
            if (deferred.contains(board.cell(i)) || anyway.contains(board.cell(i)) || !waits(i) && !isLiveSource(i)) continue;
            // the neighbours that are sources already first
            int[] pair = sourceTargetsBeside(i).filter(n -> isLiveSource(n) || waits(n) && !deferred.contains(board.cell(n)))
                .boxed().sorted(Comparator.comparing((Integer n) -> !isLiveSource(n))).limit(PAIR).mapToInt(n -> n).toArray();
            if (pair.length < PAIR) continue;
            int cost = under;
            for (int n : pair) if (!isLiveSource(n)) cost++;
            if (best == null || cost < best.cost) best = new Spot(b, y, pair, sealed, cost);
        }
        return best;
    }

    /** A water cell still to fill, whether its place is open yet or not. */
    private boolean waits(int i) {
        Verdict v = board.verdictAt(i);
        return v == Verdict.POUR || v == Verdict.BREAK;
    }

    private boolean canRefill(int i) {
        if (!isSourceTarget(i) || sourceTargetsBeside(i).count() < PAIR) return false;
        int below = board.index(board.cell(i).offset(0, -1, 0));
        if (below < 0 || facts.airTarget(below)) return States.isSolid(below(i), board.facts());
        return isSourceTarget(below) || !States.isWet(board.target(below)) && States.isSolid(board.target(below), board.facts());
    }

    private IntStream sourceTargetsBeside(int i) {
        return beside(i).filter(n -> n >= 0 && isSourceTarget(n));
    }

    private IntStream beside(int i) {
        Cell c = board.cell(i);
        return Arrays.stream(ACROSS).mapToInt(s -> board.index(c.offset(s[0], s[1], s[2])));
    }

    private boolean isSourceTarget(int i) {
        String target = board.target(i);
        return States.isSource(target) && !isLava(i);
    }

    private long liveSourcesBeside(int i) {
        Cell c = board.cell(i);
        return Arrays.stream(ACROSS).filter(s -> isWaterSource(board.world().state(c.offset(s[0], s[1], s[2])))).count();
    }

    private boolean isLiveSource(int i) {
        return isWaterSource(board.world().state(board.cell(i)));
    }

    private boolean holdsWaterNow(int i) {
        String below = below(i);
        return isWaterSource(below) || States.isSolid(below, board.facts());
    }

    private String below(int i) {
        return board.world().state(board.cell(i).offset(0, -1, 0));
    }

    private static boolean isWaterSource(String state) {
        return States.isSource(state) && !States.parse(state).name().equals(States.LAVA);
    }

    private boolean isLava(int i) {
        return States.parse(board.target(i)).name().equals(States.LAVA);
    }

    private boolean isPlant(int i) {
        return !facts.fluid(i) && !States.isWaterlogged(board.target(i));
    }

    /** A cell that holds water and no block that must stand first. */
    private boolean isOpenWater(int i) {
        return !isLava(i) && !States.isWaterlogged(board.target(i));
    }

    private int[] flood(int from, int basin, Map<Integer, Integer> basinOf) {
        boolean isLava = isLava(from);
        List<Integer> found = new ArrayList<>();
        ArrayDeque<Integer> open = new ArrayDeque<>(List.of(from));
        basinOf.put(from, basin);
        while (!open.isEmpty()) {
            int i = open.poll();
            found.add(i);
            around(i, true).filter(n -> !facts.airTarget(n) && States.isWet(board.target(n)) && isLava(n) == isLava)
                .forEach(n -> {
                    if (basinOf.putIfAbsent(n, basin) == null) open.add(n);
                });
        }
        return found.stream().sorted(Comparator.comparingInt((Integer i) -> board.cell(i).y()).thenComparing(i -> i))
            .mapToInt(i -> i).toArray();
    }

    private boolean closedIn(int i) {
        Cell c = board.cell(i);
        for (int[] d : new int[][] {{0, 1, 0}, ACROSS[0], ACROSS[1], ACROSS[2], ACROSS[3]}) {
            int n = board.index(c.offset(d[0], d[1], d[2]));
            if (n < 0 || facts.passable(n) && !States.isWet(board.target(n))) return false;
        }
        return true;
    }

    /** The still water and lava cells, as template indices, over which a lid has to wait. */
    BitSet beforeTheirLids() {
        BitSet out = new BitSet();
        for (int b = 0; b < closed.length; b++) {
            if (!closed[b]) continue;
            for (int k = start[b]; k < start[b + 1]; k++) if (States.isSource(board.target(wet[k]))) out.set(wet[k]);
        }
        return out;
    }

    /** The template cells beside and below, and with {@code up} also above. */
    private IntStream around(int i, boolean up) {
        Cell c = board.cell(i);
        IntStream vertical = up ? IntStream.of(board.index(c.offset(0, -1, 0)), board.index(c.offset(0, 1, 0)))
            : IntStream.of(board.index(c.offset(0, -1, 0)));
        return IntStream.concat(beside(i), vertical).filter(n -> n >= 0);
    }

    private int[] wallsOf(int[] basin) {
        IntStream sides = Arrays.stream(basin).flatMap(i -> around(i, false)).filter(n -> !facts.airTarget(n)
            && !States.isWet(board.target(n)) && !AFTER_WATER.contains(States.parse(board.target(n)).name())
            && !States.livesInWater(board.target(n)));
        IntStream blocks = Arrays.stream(basin).filter(i -> States.isWaterlogged(board.target(i)));
        return IntStream.concat(sides, blocks).distinct().toArray();
    }
}
