package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Taking the scaffolding down once the build is done. */
public final class Cleanup {
    private Cleanup() {}

    private static boolean grounded(WorldView world, Cell p) {
        String below = world.state(p.offset(0, -1, 0));
        if (below == null) return false;
        String id = States.parse(below).name();
        return !States.REPLACEABLE.contains(id) && !id.equals(ScaffoldGame.BLOCK);
    }

    /** How far each piece of scaffolding among these cells hangs from its column ({@link ScaffoldGame#distances}). */
    public static Map<Cell, Integer> hangs(WorldView world, Collection<Cell> scaffolds) {
        List<Cell> ropes = scaffolds.stream().filter(p -> States.isScaffolding(world.state(p))).toList();
        return ScaffoldGame.distances(ropes, p -> grounded(world, p));
    }

    /**
     * Cells to break for scaffold cells still standing (top first: y descending, then x, z), once the
     * build is done. Scaffolding blocks hang from the ones standing on the ground: breaking those
     * roots drops the rest with them, so only the roots are broken ({@link ScaffoldGame}).
     */
    public static List<Cell> actions(Template template, WorldView world, Collection<Cell> scaffolds) {
        Set<Cell> ropes = new HashSet<>();
        for (Cell p : scaffolds) if (States.isScaffolding(world.state(p))) ropes.add(p);
        // A rope has ground when the cell under it is neither replaceable nor scaffolding (looser than
        // the sturdy-top rule used to place it, as scaffolding.py's roots take any solid block).
        Set<Cell> falls = new HashSet<>(ropes);
        falls.removeAll(ScaffoldGame.roots(ropes, p -> grounded(world, p)));
        List<Cell> order = new ArrayList<>(scaffolds);
        order.sort(Comparator.comparingInt((Cell c) -> -c.y()).thenComparingInt(Cell::x).thenComparingInt(Cell::z));
        List<Cell> out = new ArrayList<>();
        for (Cell pos : order) {
            String cell = world.state(pos);
            if (cell == null || States.AIR.contains(States.parse(cell).name()) || falls.contains(pos)) continue;
            String target = template.cells().get(pos);
            if (target != null && States.same(target, cell)) continue; // the build itself ended up using this cell
            out.add(pos);
        }
        return out;
    }
}
