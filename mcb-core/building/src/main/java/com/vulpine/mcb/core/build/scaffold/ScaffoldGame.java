package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * How scaffolding behaves, from the game's own rules (ScaffoldingBlock and ScaffoldingBlockItem,
 * 26.x). Every scaffolding block stores a distance (0-7): 0 when the block under it is sturdy; the
 * distance of a scaffolding block directly below it; else 1 + the smallest distance among its four
 * horizontal scaffolding neighbours; 7 when none holds. A block that reaches 7 is destroyed, so a
 * tower stands on the ground, a bridge may reach 6 blocks sideways from a supported column, and
 * breaking the supported block (the root) brings down everything that hung from it. The body places
 * sneaking, so a click on a face means "the cell beyond the run of scaffolding on that face".
 */
public final class ScaffoldGame {
    /** The block id. */
    public static final String BLOCK = States.SCAFFOLDING;
    /** The distance at which a block falls. */
    public static final int UNSTABLE = 7;

    private ScaffoldGame() {}

    /** The distance every block of {@code scaffolds} settles at; {@code sturdyBelow(p)}: is the cell under p a solid block (not one of the scaffolds). */
    public static Map<Cell, Integer> distances(Collection<Cell> scaffolds, Predicate<Cell> sturdyBelow) {
        Set<Cell> cells = new HashSet<>(scaffolds);
        Map<Cell, Integer> dist = new HashMap<>();
        for (Cell p : cells) dist.put(p, sturdyBelow.test(p) ? 0 : UNSTABLE);
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Cell p : cells) {
                if (dist.get(p) == 0) continue;
                Cell below = p.offset(0, -1, 0);
                int best = cells.contains(below) ? dist.get(below) : UNSTABLE;
                for (int[] v : Dirs.FLAT) {
                    Cell n = Dirs.add(p, v);
                    if (cells.contains(n)) best = Math.min(best, dist.get(n) + 1);
                }
                if (best < dist.get(p)) {
                    dist.put(p, best);
                    changed = true;
                }
            }
        }
        return dist;
    }

    /** What still stands after {@code removed} are broken (everything unstable drops). */
    public static Set<Cell> survivors(Collection<Cell> scaffolds, Predicate<Cell> sturdyBelow, Collection<Cell> removed) {
        Set<Cell> gone = new HashSet<>(removed);
        List<Cell> left = new ArrayList<>();
        for (Cell p : scaffolds) if (!gone.contains(p)) left.add(p);
        Set<Cell> out = new TreeSet<>();
        distances(left, sturdyBelow).forEach((p, d) -> {
            if (d < UNSTABLE) out.add(p);
        });
        return out;
    }

    /** The blocks standing on solid ground, sorted. Breaking only these takes down the lot in one hit each. */
    public static List<Cell> roots(Collection<Cell> scaffolds, Predicate<Cell> sturdyBelow) {
        return new TreeSet<>(scaffolds).stream().filter(sturdyBelow).toList();
    }

    /** Would a scaffolding block at {@code pos} stay (distance below 7)? */
    public static boolean canPlace(Cell pos, Collection<Cell> scaffolds, Predicate<Cell> sturdyBelow) {
        Set<Cell> cells = new HashSet<>(scaffolds);
        cells.add(pos);
        return distances(cells, sturdyBelow).get(pos) < UNSTABLE;
    }
}
