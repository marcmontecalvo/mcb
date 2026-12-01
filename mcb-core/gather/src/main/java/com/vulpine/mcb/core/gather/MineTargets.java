package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldScan;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Which block to mine next: the one place that chooses, so a goal that takes many candidates at once can
 * replace it. One scan serves until it is used up or the body has left its area; every use reads the live block.
 */
final class MineTargets {
    enum Answer { FOUND, WIDEN, CLAIMED, NONE }

    private static final int LOCAL_RADIUS = 24;
    private final GatherOps ops;
    private final JobContext context;
    private final GamePack pack;
    private final Set<String> kinds;
    private final Cell home;
    private final int radius;
    private final boolean local;
    private final Map<Cell, String> known = new LinkedHashMap<>();
    private final Set<Cell> rejected = new HashSet<>();
    private Cell centre;
    private int limit = 256;
    private boolean truncated;
    private Cell chosen;

    MineTargets(GatherOps ops, JobContext context, GamePack pack, Collection<String> kinds, Cell home, int radius, boolean local) {
        this.ops = ops;
        this.context = context;
        this.pack = pack;
        this.kinds = Set.copyOf(kinds);
        this.home = home;
        this.radius = radius;
        this.local = local;
    }

    Cell chosen() { return chosen; }
    String block(Cell cell) { return known.get(cell); }
    boolean anyRejected() { return !rejected.isEmpty(); }

    /** Chooses a block {@code claim} accepts. {@code CLAIMED} means others hold every block there is. */
    Answer next(long tick, int need, Predicate<Cell> claim) {
        Cell here = ops.body.pose().cell();
        boolean fresh = centre == null || left(here);
        if (fresh) scan(here);
        while (true) {
            var valid = known.keySet().stream().filter(this::valid).toList();
            var choices = Candidates.byYield(valid, here, need);
            for (boolean spread : List.of(true, false)) {
                for (Cell cell : choices) {
                    if (spread && ops.board.busy(patchOf(cell), tick) || !claim.test(cell)) continue;
                    chosen = cell;
                    return Answer.FOUND;
                }
            }
            if (fresh) {
                if (truncated) {
                    limit = (int) Math.min(Integer.MAX_VALUE, (long) limit * 2);
                    centre = null;
                    return Answer.WIDEN;
                }
                return choices.isEmpty() ? Answer.NONE : Answer.CLAIMED;
            }
            scan(here);
            fresh = true;
        }
    }

    List<Cell> around(Cell here, int distance) {
        return known.keySet().stream().filter(c -> c.distanceSquared(here) <= (long) distance * distance && valid(c)).toList();
    }

    /** The live block is still one this body may take from where it stands. */
    boolean valid(Cell cell) {
        String kind = known.get(cell);
        if (kind == null || rejected.contains(cell)) return false;
        Cell here = ops.body.pose().cell();
        var source = pack.sources().get(kind);
        boolean underground = source != null && "underground".equals(source.where());
        if (local && !Candidates.near(cell, home)) return false;
        if (underground ? !local && !Candidates.seenNear(cell, here, here.y(), radius) : cell.y() < here.y() - 12) return false;
        String current = context.world().state(cell);
        return current != null && BlockState.name(current).equals(kind)
            && Candidates.sealed(context.world(), cell, !underground)
            && Candidates.floored(context.world(), cell, here);
    }

    /** Not again in this task: the body could not work it from where its own walk ended. */
    void reject(Cell cell) { rejected.add(cell); }

    void rejectAround(Cell cell) {
        known.keySet().stream().filter(p -> p.distanceSquared(cell) <= 36).forEach(rejected::add);
    }

    static ClaimKey patchOf(Cell cell) { return ClaimKey.zone("patch:" + Candidates.patch(cell).text()); }

    private boolean left(Cell here) {
        return !local && (Math.hypot(here.x() - centre.x(), here.z() - centre.z()) > radius / 2.0
            || Math.abs(here.y() - centre.y()) > 16);
    }

    private void scan(Cell here) {
        centre = local ? home : here;
        var found = context.scan().find(new WorldScan.Query(kinds, centre, local ? LOCAL_RADIUS : radius,
            local ? 6 : 48, local ? 12 : 48, limit));
        truncated = found.size() >= limit;
        known.clear();
        found.forEach(f -> known.put(f.cell(), f.block()));
    }
}
