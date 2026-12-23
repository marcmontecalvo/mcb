package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.TemplateCells;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import java.util.Arrays;
import java.util.BitSet;

/** Template air that the finished shell would close in: no place to put a foothold. */
public final class SealedAir {
    private SealedAir() {}

    /**
     * Template air cells with no 6-neighbour path through passable template cells to the outside
     * (doors, gates, trapdoors and supported details count as passable). A foothold placed inside
     * one would be sealed in once the shell closes (run 20261120T175636584118Z: dirt at
     * (-12, 75, 63) under the roof ridge).
     */
    public static FixedCells of(Template template, BlockFacts facts) {
        TemplateCells cells = template.cells();
        int n = cells.size();
        boolean[] passes = new boolean[cells.kinds().size()], air = new boolean[passes.length];
        for (int k = 0; k < passes.length; k++) {
            String state = cells.kinds().get(k);
            passes[k] = States.templatePassable(state, facts);
            air[k] = States.AIR.contains(States.parse(state).name());
        }
        // Flood in from every passable cell on the template's boundary.
        BitSet seen = new BitSet(n);
        int[] todo = new int[64];
        int left = 0;
        for (int i = 0; i < n; i++) {
            if (!passes[cells.kind(i)]) continue;
            Cell p = cells.cell(i);
            for (int[] v : Dirs.NEIGHBOURS) {
                if (cells.index(p.x() + v[0], p.y() + v[1], p.z() + v[2]) >= 0) continue;
                seen.set(i);
                if (left == todo.length) todo = Arrays.copyOf(todo, left * 2);
                todo[left++] = i;
                break;
            }
        }
        while (left > 0) {
            Cell p = cells.cell(todo[--left]);
            for (int[] v : Dirs.NEIGHBOURS) {
                int next = cells.index(p.x() + v[0], p.y() + v[1], p.z() + v[2]);
                if (next < 0 || !passes[cells.kind(next)] || seen.get(next)) continue;
                seen.set(next);
                if (left == todo.length) todo = Arrays.copyOf(todo, left * 2);
                todo[left++] = next;
            }
        }
        return cells.where(i -> air[cells.kind(i)] && passes[cells.kind(i)] && !seen.get(i));
    }
}
