package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.BlockFacts;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Template air that the finished shell would close in: no place to put a foothold. */
public final class SealedAir {
    private SealedAir() {}

    /**
     * Template air cells with no 6-neighbour path through passable template cells to the outside
     * (doors, gates, trapdoors and supported details count as passable). A foothold placed inside
     * one would be sealed in once the shell closes (run 20261120T175636584118Z: dirt at
     * (-12, 75, 63) under the roof ridge).
     */
    public static Set<Cell> of(Template template, BlockFacts facts) {
        Map<Cell, String> cells = template.cells();
        Set<Cell> passable = new HashSet<>();
        for (Map.Entry<Cell, String> e : cells.entrySet()) {
            if (States.templatePassable(e.getValue(), facts)) passable.add(e.getKey());
        }
        // Flood in from every passable cell on the template's boundary.
        Set<Cell> seen = new HashSet<>();
        Deque<Cell> todo = new ArrayDeque<>();
        for (Cell p : passable) {
            for (int[] v : Dirs.NEIGHBOURS) {
                if (!cells.containsKey(Dirs.add(p, v))) {
                    seen.add(p);
                    todo.push(p);
                    break;
                }
            }
        }
        while (!todo.isEmpty()) {
            Cell p = todo.pop();
            for (int[] v : Dirs.NEIGHBOURS) {
                Cell n = Dirs.add(p, v);
                if (passable.contains(n) && seen.add(n)) todo.push(n);
            }
        }
        Set<Cell> sealed = new TreeSet<>();
        for (Cell p : passable) {
            if (!seen.contains(p) && States.AIR.contains(States.parse(cells.get(p)).name())) sealed.add(p);
        }
        return sealed;
    }
}
