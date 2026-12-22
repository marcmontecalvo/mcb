package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * {@link Batch#plan} for a flying body. On foot the ground leaves a few stands per block and every one is asked; in the
 * air every open cell is a stand, so a site of a thousand blocks has a million pairs to ask and the server stopped.
 * Here each spot starts from the nearest work left (its anchor), the hover cells around it are ranked by arithmetic, and
 * only the best {@link #LOOKED} that do the anchor are asked what else they do.
 */
final class HoverPlan {
    /** Spots asked in full for each one planned. */
    private static final int LOOKED = 8;
    /** Works one spot is asked for: the nearest to its eye. The others wait for the next spot. */
    private static final int WORKS = 32;
    /** Works that rank the hover cells of an anchor: the nearest to it. */
    private static final int NEARBY = 64;
    /** Anchors without a known walk before the search from their stands back to the body; doubles each time it finds none. */
    private static final int FAR = 8;
    /** Reach checks after which a plan that has a spot already ends, with the rest unseen. */
    private static final long BUDGET = 8_000;

    private final Batch batch;
    private final double reach;
    private final Cell from;
    private final Set<Cell> occupied;
    private final Set<Cell> claimed;
    private final int maxDrop;
    private final List<Work> remaining;
    private final List<Work> along;
    private final long started;
    private boolean unseen;

    HoverPlan(Batch batch, double reach, Cell from, Collection<Work> pending, Collection<Work> riders,
              Set<Cell> occupied, Set<Cell> claimed, int maxDrop) {
        this.batch = batch;
        this.reach = reach;
        this.from = from;
        this.occupied = occupied;
        this.claimed = claimed;
        this.maxDrop = maxDrop;
        this.remaining = new ArrayList<>(pending);
        this.along = new ArrayList<>(riders);
        this.started = batch.checks();
    }

    Batch.Plan run(ReachWorld world, int limit) {
        var out = new ArrayList<SpotWork>();
        ReachWorld done = world;
        while (!remaining.isEmpty() && out.size() < limit) {
            Batch.Option best = next(done, !out.isEmpty());
            if (best == null) break;
            out.add(new SpotWork(batch.spot(done, best), best.works()));
            if (best.walk() < 0) break; // every work left was asked, and none has a known walk
            remaining.removeAll(best.works());
            along.removeAll(best.works());
            for (Work w : best.works()) done = Batch.apply(done, w);
        }
        return new Batch.Plan(out, unseen);
    }

    /** A hover cell that does an anchor. */
    private record Hover(Cell stand, int walk, int near, boolean claimed) {}

    /** The next spot: at the nearest work with a stand the body can fly to; else one with no known walk; null when no work has a stand. */
    private Batch.Option next(ReachWorld done, boolean budgeted) {
        WalkFlood flood = new Spots(done, reach).flood(from, maxDrop);
        var check = new ReachCheck(done, reach, true);
        var search = new SpotSearch(done, check);
        var far = new ArrayList<Hover>();
        Hover unwalked = null;
        int anchors = 0;
        int chunk = FAR;
        for (Work anchor : nearest(remaining, from)) {
            if (budgeted && batch.checks() - started > BUDGET) {
                unseen = true;
                return null;
            }
            if (hopeless(done, anchor)) continue;
            List<Hover> hovers = hovers(done, search, check, flood, anchor);
            if (hovers.isEmpty()) continue;
            if (hovers.getFirst().walk() >= 0) {
                Batch.Option best = best(done, hovers);
                if (best != null) return best;
                continue;
            }
            if (unwalked == null) unwalked = hovers.getFirst();
            if (!flood.limited()) continue;
            far.addAll(hovers);
            if (++anchors < chunk) continue;
            Batch.Option met = meet(done, flood, far);
            if (met != null) return met;
            far.clear();
            anchors = 0;
            chunk *= 2;
        }
        Batch.Option met = far.isEmpty() ? null : meet(done, flood, far);
        if (met != null) return met;
        return unwalked == null ? null : best(done, List.of(unwalked));
    }

    /** The stand of {@code far} whose walk the search back from them finds, or null. */
    private Batch.Option meet(ReachWorld done, WalkFlood flood, List<Hover> far) {
        WalkBack back = WalkBack.meet(done, flood, far.stream().map(Hover::stand).distinct().toList(), maxDrop, WalkFlood.LIMIT);
        if (back.stand() == null || back.cost() < 0) {
            unseen |= back.limited();
            return null;
        }
        return best(done, List.of(new Hover(back.stand(), back.cost(), 0, claimed.contains(back.stand()))));
    }

    /** What each hover cell does of all the work near it, and the best of them; null when none does any pending work. */
    private Batch.Option best(ReachWorld done, List<Hover> hovers) {
        var wantedWorks = new HashSet<>(remaining);
        var options = new ArrayList<Batch.Option>();
        Batch.Option best = null;
        for (Hover h : hovers) {
            List<Work> works = batch.inPasses(done, h.stand(), near(h.stand()));
            int wanted = 0;
            for (Work w : works) if (wantedWorks.contains(w)) wanted++;
            if (wanted == 0) continue;
            var option = new Batch.Option(h.stand(), works, wanted + works.size(), h.walk(), Stands.cleanFeet(done, h.stand()), h.claimed());
            options.add(option);
            if (best == null || Batch.ORDER.compare(option, best) < 0) best = option;
        }
        return best != null && best.walk() >= 0 && Batch.places(best.works()) ? batch.soundFirst(done, options, best) : best;
    }

    /** The {@link #WORKS} works nearest the stand's eye and in its reach, in the order they were asked for: pending first, then riders. */
    private List<Work> near(Cell stand) {
        Vec eye = ReachCheck.eyeAt(stand);
        var asked = new ArrayList<Work>();
        for (Work w : remaining) if (inReach(eye, w)) asked.add(w);
        for (Work w : along) if (inReach(eye, w)) asked.add(w);
        if (asked.size() <= WORKS) return asked;
        var kept = new HashSet<>(asked.stream().sorted(Comparator.comparingDouble(w -> squared(eye, w.cell()))).limit(WORKS).toList());
        asked.removeIf(w -> !kept.contains(w));
        return asked;
    }

    /** The best ranked hover cells that do the anchor, at most {@link #LOOKED}: all with a known walk, or all without. */
    private List<Hover> hovers(ReachWorld done, SpotSearch search, ReachCheck check, WalkFlood flood, Work anchor) {
        Goal.Reach goal = anchor.goal();
        double arm = check.reach(goal) + CORNER;
        List<Work> nearby = nearest(remaining, anchor.cell());
        if (nearby.size() > NEARBY) nearby = nearby.subList(0, NEARBY);
        var ranked = new ArrayList<Hover>();
        for (Cell stand : search.around(goal)) {
            Vec eye = ReachCheck.eyeAt(stand);
            if (squared(eye, anchor.cell()) > arm * arm) continue;
            if (occupied.contains(stand) || goal.avoid().contains(stand)) continue;
            int near = 0;
            for (Work w : nearby) if (inReach(eye, w)) near++;
            ranked.add(new Hover(stand, flood.cost(stand), Math.min(near, WORKS), claimed.contains(stand)));
        }
        ranked.sort(RANK);
        var out = new ArrayList<Hover>();
        for (Hover h : ranked) {
            if (out.size() >= LOOKED || !out.isEmpty() && h.walk() < 0 && out.getFirst().walk() >= 0) break;
            if (!done.standable(h.stand())) continue;
            batch.counted();
            if (search.refused(h.stand(), goal, Set.of()) == null) out.add(h);
        }
        return out;
    }

    /** No eye anywhere does it yet: a break shut in by full blocks, or a place with nothing beside it to click. */
    private static boolean hopeless(ReachWorld done, Work w) {
        if (w.purpose() == Goal.Purpose.USE) return false;
        for (Face face : Face.values()) {
            Cell beside = face.step(w.cell());
            if (w.purpose() == Goal.Purpose.PLACE) {
                String state = done.state(beside);
                if (state == null || !BlockState.isAir(state)) return false;
            } else {
                var seen = done.seen(beside);
                if (seen == null || !seen.contains(Box3.FULL)) return false;
            }
        }
        return true;
    }

    /** From a block's centre to its corner: a block in reach has its centre at most this much farther. */
    private static final double CORNER = Math.sqrt(3) / 2;

    private boolean inReach(Vec eye, Work w) {
        double arm = Math.min(reach, w.goal().distance()) + CORNER;
        return squared(eye, w.cell()) <= arm * arm;
    }

    private static double squared(Vec eye, Cell c) {
        double dx = c.x() + 0.5 - eye.x();
        double dy = c.y() + 0.5 - eye.y();
        double dz = c.z() + 0.5 - eye.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private static List<Work> nearest(List<Work> works, Cell to) {
        Vec at = ReachCheck.eyeAt(to);
        var out = new ArrayList<>(works);
        out.sort(Comparator.<Work>comparingDouble(w -> squared(at, w.cell())).thenComparing(Work::cell));
        return out;
    }

    /** As {@link Batch#ORDER}, by what is known without a check: walkable, unclaimed, most nearby work per step, cheaper walk, cell. */
    private static final Comparator<Hover> RANK = (a, b) -> {
        int c = Boolean.compare(a.walk() < 0, b.walk() < 0);
        if (c != 0) return c;
        c = Boolean.compare(a.claimed(), b.claimed());
        if (c != 0) return c;
        c = Long.compare((long) b.near() * (1 + Math.max(a.walk(), 0)), (long) a.near() * (1 + Math.max(b.walk(), 0)));
        if (c != 0) return c;
        c = Integer.compare(a.walk(), b.walk());
        return c != 0 ? c : a.stand().compareTo(b.stand());
    };
}
