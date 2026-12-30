package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** A free cell to put a station (crafting table, furnace, chest) in near a point. */
public final class FreeSpot {
    private static final int RANGE = 2, WIDE = 5, LEVELS = 4;
    /** Manhattan distance first, then dx, then dz: the order the cells are offered in, fixed. */
    private static final List<int[]> LEVEL = offsets(RANGE, 0);
    /** The same for the cells further off, above and below. */
    private static final List<int[]> AROUND = offsets(WIDE, LEVELS);

    private FreeSpot() {}

    /**
     * The nearest air cell (Manhattan order) with a face to click under it that is not a chest's lid and air
     * above, not the body's feet and not in {@code taken} (spots tried, claimed by others or occupied by
     * bodies): level with {@code center} and within 2 of it, else within 5 and up to 4 above or below.
     */
    public static Optional<Cell> near(ReachWorld world, Cell center, Cell bodyFeet, Set<Cell> taken) {
        return level(world, center, bodyFeet, taken).or(() -> first(world, center, bodyFeet, taken, AROUND));
    }

    static Optional<Cell> level(ReachWorld world, Cell center, Cell bodyFeet, Set<Cell> taken) {
        return first(world, center, bodyFeet, taken, LEVEL);
    }

    private static Optional<Cell> first(ReachWorld world, Cell center, Cell bodyFeet, Set<Cell> taken, List<int[]> offsets) {
        for (int[] o : offsets) {
            Cell c = center.offset(o[0], o[2], o[1]);
            if (taken.contains(c) || c.equals(bodyFeet)) continue;
            if (free(world, c)) return Optional.of(c);
        }
        return Optional.empty();
    }

    /** An air cell with a face to click under it that is not a chest's lid, and air above. */
    public static boolean free(ReachWorld world, Cell c) {
        if (!BlockState.isAir(world.state(c)) || !BlockState.isAir(world.state(c.offset(0, 1, 0)))) return false;
        Cell under = c.offset(0, -1, 0);
        String below = world.state(under);
        return below != null && hasFace(world, under, below) && !lidBelow(below);
    }

    /**
     * A support with a face to click: collision, or scaffolding (a lattice with none that is clicked
     * like any block). Replaceable blocks and flowers have none: run 20261117T030711461347Z chose the
     * air over a red tulip three times and no stance saw a face there.
     */
    private static boolean hasFace(ReachWorld world, Cell cell, String state) {
        if (Stands.isScaffolding(state)) return true;
        return !world.blocks().replaceable(state) && !world.collision(cell).isEmpty();
    }

    /** A chest or shulker box: a block on top keeps it shut (run 20261117T013027902540Z: cannot_open ever after). */
    private static boolean lidBelow(String state) {
        String name = BlockState.name(state);
        return name.endsWith("chest") || name.endsWith("shulker_box");
    }

    private static List<int[]> offsets(int range, int levels) {
        var all = new ArrayList<int[]>();
        for (int dx = -range; dx <= range; dx++) {
            for (int dz = -range; dz <= range; dz++) {
                for (int dy = -levels; dy <= levels; dy++) all.add(new int[] {dx, dz, dy});
            }
        }
        all.sort(Comparator.<int[]>comparingInt(d -> Math.abs(d[0]) + Math.abs(d[1]) + Math.abs(d[2])).thenComparingInt(d -> d[0])
            .thenComparingInt(d -> d[1]).thenComparingInt(d -> d[2]));
        return List.copyOf(all);
    }
}
