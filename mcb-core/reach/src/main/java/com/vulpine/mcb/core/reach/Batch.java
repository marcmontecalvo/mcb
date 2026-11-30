package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Everything one standing spot reaches: the main walking saving (one spot, many edits). */
public final class Batch {
    private final ReachWorld world;
    private final double reach;
    private final Spots spots;

    public Batch(ReachWorld world) {
        this(world, ReachCheck.REACH);
    }

    /** A different reach (creative 5.0, a test's short arm); the body's own is {@link ReachCheck#REACH}. */
    public Batch(ReachWorld world, double reach) {
        this.world = world;
        this.reach = reach;
        this.spots = new Spots(world, reach);
    }

    /**
     * The pending work doable from {@code stand} (its centre eye), in an order that works: each
     * item is checked on the world with the items before it done, so a row placed block by block
     * along its own new faces counts whole. Work in the body's own cells is never included.
     */
    public List<Work> from(Cell stand, Collection<Work> pending) {
        return doable(world, ReachCheck.eyeAt(stand), stand, pending);
    }

    /**
     * Spots to work the pending set from, best first: most work per walking cost, claimed and
     * occupied cells as in {@link Spots}. At most {@code limit} spots.
     */
    public List<SpotWork> plan(Cell from, Collection<Work> pending, Set<Cell> occupied, Set<Cell> claimed,
                               int maxDrop, int limit) {
        var remaining = new ArrayList<>(pending);
        var out = new ArrayList<SpotWork>();
        if (limit <= 0 || remaining.isEmpty()) return out;
        // Later spots are planned on the world with the earlier spots' work done: a bridge cell is held
        // only by the one before it, and a placed block can take a stand or a walk away.
        ReachWorld done = world;
        while (!remaining.isEmpty() && out.size() < limit) {
            Spots now = done == world ? spots : new Spots(done, reach);
            // Every stand that does at least one of the works alone: a stand doing a set does one of them from its own.
            var candidates = new TreeSet<Cell>();
            for (Work w : remaining) {
                candidates.addAll(now.stands(SpotRequest.of(w.goal(), from).occupied(occupied).claimed(claimed).maxDrop(maxDrop)));
            }
            Map<Cell, Integer> flood = now.flood(from, maxDrop);
            Option best = null;
            for (Cell stand : candidates) {
                List<Work> works = doable(done, ReachCheck.eyeAt(stand), stand, remaining);
                if (works.isEmpty()) continue;
                var option = new Option(stand, works, flood.getOrDefault(stand, -1), Stands.cleanFeet(done, stand), claimed.contains(stand));
                if (best == null || ORDER.compare(option, best) < 0) best = option;
            }
            if (best == null) break;
            out.add(new SpotWork(spot(done, best), best.works()));
            remaining.removeAll(best.works());
            for (Work w : best.works()) done = apply(done, w);
        }
        return out;
    }

    /** The greedy fixed point behind {@link #from}, for any eye (a sound spot repeats it from the off-centre ones). */
    private List<Work> doable(ReachWorld base, Vec eye, Cell stand, Collection<Work> pending) {
        var left = new ArrayList<Work>(pending);
        left.removeIf(w -> w.cell().equals(stand) || w.cell().equals(stand.offset(0, 1, 0)));
        var taken = new ArrayList<Work>();
        ReachWorld now = base;
        boolean progress = true;
        while (progress) {
            progress = false;
            var check = new ReachCheck(now, reach);
            for (Work w : left) {
                if (!check.check(eye, w.goal(), Set.of()).ok()) continue;
                taken.add(w);
                left.remove(w);
                now = apply(now, w);
                progress = true;
                break; // the world changed: the first pending item is asked again
            }
        }
        return taken;
    }

    /** The world after a work: a place is there, a break is air; a use changes nothing. */
    private static ReachWorld apply(ReachWorld now, Work w) {
        return switch (w.purpose()) {
            case PLACE -> now.with(Map.of(w.cell(), w.state()));
            case BREAK -> now.with(Map.of(w.cell(), BlockState.AIR));
            case USE -> now;
        };
    }

    private Spot spot(ReachWorld base, Option o) {
        boolean sound = Stands.sound(o.stand(), eye -> doable(base, eye, o.stand(), o.works()).size() == o.works().size());
        return new Spot(o.stand(), o.walk(), sound, 0, o.claimed());
    }

    /** A stand with the works it does and what ranks it. */
    private record Option(Cell stand, List<Work> works, int walk, boolean clean, boolean claimed) {}

    /**
     * Walkable first, clean feet, unclaimed, then most work per step walked (compared by cross
     * multiplication, so no rounding decides a tie), cheaper walk, cell.
     */
    private static final Comparator<Option> ORDER = (a, b) -> {
        int c = Boolean.compare(a.walk() < 0, b.walk() < 0);
        if (c != 0) return c;
        c = Boolean.compare(!a.clean(), !b.clean());
        if (c != 0) return c;
        c = Boolean.compare(a.claimed(), b.claimed());
        if (c != 0) return c;
        long left = (long) a.works().size() * (1 + Math.max(b.walk(), 0));
        long right = (long) b.works().size() * (1 + Math.max(a.walk(), 0));
        c = Long.compare(right, left);
        if (c != 0) return c;
        c = Integer.compare(a.walk(), b.walk());
        return c != 0 ? c : a.stand().compareTo(b.stand());
    };
}
