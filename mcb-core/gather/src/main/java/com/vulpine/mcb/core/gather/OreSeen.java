package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.SourceFacts.DepositKind;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldScan;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The ore one body comes by that nobody asked for. It looks round itself as it goes, and at each clean point it is told
 * of the nearest vein it saw an open face of: ore it walks past or digs beside, not ore it would travel for. Ore the
 * body was ever after itself is the pool's, and never comes by this way.
 */
final class OreSeen {
    /** How far beside the body, and above and below it, ore is come by. */
    private static final int REACH = 8, LEVELS = 4;
    /** It looks again once it has gone this far: every place on its way is within a look. */
    private static final int STRIDE = 4;
    /** A vein passed on a long walk is not gone back to from further than this. */
    private static final int BACK = 16;
    /** So far from where it turned back it is on its way again, also when that leads somewhere new. */
    private static final int AGAIN = 12;
    /** More ore than lies in the area looked at. */
    private static final int LIMIT = 4096;
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private final GatherJob job;
    private final GatherOps ops;
    private final Set<Deposit> seen = new LinkedHashSet<>();
    private final Set<Deposit> through = new HashSet<>();
    private final Set<String> soughtAfter = new HashSet<>();
    private Cell looked;
    /** Where it left its own work for ore, and where it turned back from there; null when it is not off for any. */
    private Cell left, turned;
    /** What it had mined when it turned back: with more, it is at its own work again. */
    private int mined;

    OreSeen(GatherJob job, GatherOps ops) {
        this.job = job;
        this.ops = ops;
    }

    /** The body went out for these itself. */
    void after(Collection<String> items) { soughtAfter.addAll(items); }

    /** The vein is done with: mined, or not to be had. */
    void doneWith(Deposit vein) { through.add(vein.current()); }

    /** The body goes off for ore from here. What it comes by out there is not on its way, or vein would lead to vein. */
    void leaves() {
        if (left == null) left = ops.body.pose().cell();
        turned = null;
    }

    /** It goes on with its own work. */
    void turnsBack() {
        if (left == null || turned != null) return;
        turned = ops.body.pose().cell();
        mined = ops.mined;
    }

    /** Looks round when the body has gone on since the last look. */
    void look() {
        Cell here = ops.body.pose().cell();
        if (looked == null || looked.distanceSquared(here) >= STRIDE * STRIDE) lookFrom(here);
    }

    /** The nearest vein it came by that is still there to take, as things are now, and is not of what the plan gathers anyway. */
    Optional<Deposit> nearest(Collection<String> planned) {
        Cell here = ops.body.pose().cell();
        lookFrom(here);
        seen.removeIf(d -> d.mergedInto != null || through.contains(d) || wanted(d.item()) || d.finished());
        String me = ops.body.id();
        Cell way = left == null ? here : left;
        return seen.stream().filter(d -> !planned.contains(d.item()) && d.seats().keySet().stream().allMatch(me::equals) && away(d, way) <= BACK * BACK)
            .min(Comparator.<Deposit>comparingLong(d -> away(d, here)).thenComparingInt(d -> d.age));
    }

    private void lookFrom(Cell here) {
        looked = here;
        if (turned != null && (ops.mined > mined || left.distanceSquared(here) <= 4 || turned.distanceSquared(here) >= AGAIN * AGAIN)) left = turned = null;
        var open = new ArrayList<WorldScan.Found>();
        for (var found : job.context.scan().find(new WorldScan.Query(job.deposits.ores(), here, REACH, LEVELS, LEVELS, LIMIT))) {
            if (!open(found.cell())) continue;
            open.add(found);
            if (left != null && !beside(found.cell(), left)) continue;
            job.found(found.cell(), found.block());
            job.deposits.at(found.cell()).filter(d -> d.kind() == DepositKind.VEIN && !wanted(d.item())).ifPresent(seen::add);
        }
        job.saw(open);
    }

    private static boolean beside(Cell cell, Cell place) {
        return Math.abs(cell.x() - place.x()) <= REACH && Math.abs(cell.z() - place.z()) <= REACH
            && Math.abs(cell.y() - place.y()) <= LEVELS;
    }

    /** The block shows: nothing solid is against one of its faces. */
    private boolean open(Cell cell) {
        for (int[] f : FACES) {
            String state = job.context.world().state(cell.offset(f[0], f[1], f[2]));
            if (state != null && (BlockState.isAir(state) || !job.pack.blocks().of(BlockState.name(state)).fullCube())) return true;
        }
        return false;
    }

    private boolean wanted(String item) {
        return soughtAfter.contains(item) || job.request.wants().keySet().stream().anyMatch(want -> job.wants.fills(want, item));
    }

    private static long away(Deposit vein, Cell here) {
        return vein.cells().stream().mapToLong(here::distanceSquared).min().orElse(Long.MAX_VALUE);
    }

    /** The step that mines all of a vein. */
    static GatherStep.Gather step(Deposit vein, Collection<String> barred) {
        var blocks = List.copyOf(vein.blocks());
        return new GatherStep.Gather(blocks.getFirst(), ALL, "pickaxe", "hand", vein.item(), ALL, 0, vein.perBlock(),
            blocks.stream().skip(1).map(b -> List.of(vein.item(), b)).toList(), new GatherStep.Hold(null, List.copyOf(barred)));
    }

    /** More than any vein gives. */
    private static final int ALL = 1_000_000;
}
