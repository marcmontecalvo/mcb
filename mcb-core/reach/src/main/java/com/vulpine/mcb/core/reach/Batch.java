package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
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
        return plan(from, pending, List.of(), occupied, claimed, maxDrop, limit, false).spots();
    }

    /**
     * @param spots  best first
     * @param unseen some stand for the work left may be walkable, but the search for the walk ended before it was known
     * @param apart  when the last spot is one no walk leads to: the cells from which one leads to it or to any other stand
     *               for the work left, whoever walks; null when that is not known
     */
    public record Plan(List<SpotWork> spots, boolean unseen, Set<Cell> apart) {
        public Plan {
            spots = List.copyOf(spots);
        }
    }

    /**
     * The same for work some of which only comes along: every spot does some of {@code pending}, and the
     * {@code riders} it reaches too count half. No spot is planned for riders alone. The plan ends with the first spot
     * no walk leads to: what follows would build on work nobody can walk to do.
     */
    public Plan plan(Cell from, Collection<Work> pending, Collection<Work> riders, Set<Cell> occupied,
                               Set<Cell> claimed, int maxDrop, int limit) {
        return plan(from, pending, riders, occupied, claimed, maxDrop, limit, true);
    }

    private Plan plan(Cell from, Collection<Work> pending, Collection<Work> riders, Set<Cell> occupied,
                      Set<Cell> claimed, int maxDrop, int limit, boolean toFirstLost) {
        var along = new ArrayList<>(riders);
        var remaining = new ArrayList<>(pending);
        var out = new ArrayList<SpotWork>();
        boolean unseen = false;
        Set<Cell> apart = null;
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
            WalkFlood flood = now.flood(from, maxDrop);
            Option best = null;
            var options = new ArrayList<Option>();
            for (Cell stand : candidates) {
                var asked = new ArrayList<>(remaining);
                asked.addAll(along);
                List<Work> works = doable(done, ReachCheck.eyeAt(stand), stand, asked);
                int wanted = 0;
                for (Work w : works) if (remaining.contains(w)) wanted++;
                if (wanted == 0) continue;
                var option = new Option(stand, works, wanted + works.size(), flood.cost(stand), Stands.cleanFeet(done, stand), claimed.contains(stand));
                options.add(option);
                if (best == null || ORDER.compare(option, best) < 0) best = option;
            }
            if (best == null) break;
            if (best.walk() >= 0 && places(best.works())) best = soundFirst(done, options, best);
            if (best.walk() < 0 && flood.limited()) {
                WalkBack back = WalkBack.meet(done, flood, options.stream().map(Option::stand).toList(), maxDrop, WalkBack.LIMIT);
                unseen |= back.limited();
                apart = back.apart();
                for (Option o : options) if (o.stand().equals(back.stand())) best = o.walked(back.cost());
            }
            out.add(new SpotWork(spot(done, best), best.works()));
            if (toFirstLost && best.walk() < 0) break;
            remaining.removeAll(best.works());
            along.removeAll(best.works());
            for (Work w : best.works()) done = apply(done, w);
        }
        return new Plan(out, unseen, apart);
    }

    /**
     * What the walk to a stand costs on the world as it is, with none of a plan's work done; -1 when there is
     * none, or none is known. A spot of {@link #plan} carries the walk its body has once the spots before it are done.
     */
    public int walk(Cell from, Cell stand, int maxDrop) {
        WalkFlood flood = spots.flood(from, maxDrop);
        int cost = flood.cost(stand);
        return cost >= 0 || !flood.limited() ? cost : WalkBack.meet(world, flood, List.of(stand), maxDrop, WalkBack.LIMIT).cost();
    }

    /** The greedy fixed point behind {@link #from}, for any eye (a sound spot repeats it from the off-centre ones). */
    private List<Work> doable(ReachWorld base, Vec eye, Cell stand, Collection<Work> pending) {
        var left = new ArrayList<Work>(pending);
        left.removeIf(w -> (w.purpose() != Goal.Purpose.HANG || ReachCheck.fillsCell(w.goal()))
            && (w.cell().equals(stand) || w.cell().equals(stand.offset(0, 1, 0))));
        var taken = new ArrayList<Work>();
        ReachWorld now = base;
        // Refused on the world as it was at last asking. A block put in opens nothing but the faces it has itself, so
        // only what is beside it is asked again; asking all again took a floor of 60 cells a million reads a search.
        var refused = Collections.newSetFromMap(new IdentityHashMap<Work, Boolean>());
        boolean progress = true;
        while (progress) {
            progress = false;
            var check = new ReachCheck(now, reach);
            for (Work w : left) {
                if (refused.contains(w)) continue;
                if (!check.check(eye, w.goal(), Set.of()).ok()) {
                    refused.add(w);
                    continue;
                }
                taken.add(w);
                left.remove(w);
                now = apply(now, w);
                if (w.purpose() == Goal.Purpose.PLACE) refused.removeIf(r -> beside(r.cell(), w.cell()));
                else if (w.purpose() == Goal.Purpose.BREAK) refused.clear();
                progress = true;
                break; // the world changed: the first pending item is asked again
            }
        }
        return taken;
    }

    /** Near enough that a block in one may be what the other is placed against (a door or a bed takes two cells). */
    private static boolean beside(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) <= 2 && Math.abs(a.y() - b.y()) <= 2 && Math.abs(a.z() - b.z()) <= 2;
    }

    /** The world after a work: a place is there, a break is air; a use changes nothing. */
    private static ReachWorld apply(ReachWorld now, Work w) {
        return switch (w.purpose()) {
            case PLACE -> now.with(Map.of(w.cell(), w.state()));
            case BREAK -> now.with(Map.of(w.cell(), BlockState.AIR));
            case USE, USE_FRONT, USE_BACK, HANG, FILL -> now;
        };
    }

    private Spot spot(ReachWorld base, Option o) {
        return new Spot(o.stand(), o.walk(), sound(base, o), 0, o.claimed());
    }

    /** Every work of the option is still done from where the motor may stop, off the stand's centre. */
    private boolean sound(ReachWorld base, Option o) {
        return Stands.sound(o.stand(), eye -> doable(base, eye, o.stand(), o.works()).size() == o.works().size());
    }

    private static boolean places(List<Work> works) {
        for (Work w : works) if (w.purpose() == Goal.Purpose.PLACE) return true;
        return false;
    }

    /**
     * A place from a stand that only works from its very centre misses when the walk stops a little off it (a body on
     * a roof missed from the same stand again and again): as {@link Spots} does for one cell, the first sound one of the
     * {@link Spots#SOUND_RANKED} best of the same rank (walkable, as clean, as claimed) goes first. None sound: the best.
     */
    private Option soundFirst(ReachWorld base, List<Option> options, Option best) {
        if (sound(base, best)) return best;
        var ranked = new ArrayList<>(options);
        ranked.sort(ORDER);
        int looked = 0;
        for (Option o : ranked) {
            if (looked++ >= Spots.SOUND_RANKED) break;
            if (o == best || o.walk() < 0 || o.clean() != best.clean() || o.claimed() != best.claimed()) continue;
            if (sound(base, o)) return o;
        }
        return best;
    }

    /** A stand with the works it does and what ranks it: {@code value} counts a work twice, a rider once. */
    private record Option(Cell stand, List<Work> works, int value, int walk, boolean clean, boolean claimed) {
        Option walked(int cost) {
            return new Option(stand, works, value, cost, clean, claimed);
        }
    }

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
        long left = (long) a.value() * (1 + Math.max(b.walk(), 0));
        long right = (long) b.value() * (1 + Math.max(a.walk(), 0));
        c = Long.compare(right, left);
        if (c != 0) return c;
        c = Integer.compare(a.walk(), b.walk());
        return c != 0 ? c : a.stand().compareTo(b.stand());
    };
}
