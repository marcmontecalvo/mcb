package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.tend.AmendedCells;
import com.vulpine.mcb.core.tend.HangingVines;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The trees of a template that are grown rather than built: a sapling where the trunk starts, and room for a crown.
 * No two trees grow alike, so a log or a leaf is right wherever the crown may reach and the build has nothing else.
 */
public final class Grove {
    private static final String TREE = "tree";
    /** Air that a tree may grow into. */
    static final String ROOM = BlockState.AIR + "[" + TREE + "=true]";
    private static final int REACH = 3, HEIGHT = 9, JUNGLE_HEIGHT = 14;

    private Grove() {}

    /** The cells with {@code trees} as saplings to grow; the map itself when there is none. */
    static Map<Cell, String> of(Map<Cell, String> cells, List<Template.Tree> trees) {
        Map<Cell, String> changed = new LinkedHashMap<>();
        for (Template.Tree tree : trees) {
            for (Cell c : tree.cells()) changed.put(c, ROOM);
            changed.put(tree.base(), "minecraft:" + tree.kind() + "_sapling[" + Tend.GROWN + "=true]");
            // a tree that grows turns the grass under it to dirt
            Cell under = tree.base().offset(0, -1, 0);
            String soil = cells.get(under);
            if (soil != null && States.parse(soil).name().equals(States.GRASS)) changed.put(under, States.DIRT);
        }
        for (Template.Tree tree : trees) {
            int height = tree.kind().equals("jungle") ? JUNGLE_HEIGHT : HEIGHT;
            for (int y = 1; y <= height; y++) {
                for (int x = -REACH; x <= REACH; x++) for (int z = -REACH; z <= REACH; z++) {
                    Cell c = tree.base().offset(x, y, z);
                    String state = cells.get(c);
                    if (state != null && BlockState.isAir(state)) changed.putIfAbsent(c, ROOM);
                }
            }
        }
        return AmendedCells.of(cells, changed);
    }

    /** {@code have} is part of a tree, where one may grow. */
    private static boolean inCrown(BlockState want, BlockState have) {
        return "true".equals(want.property(TREE)) && (have.name().endsWith("_log") || have.name().endsWith("_leaves"));
    }

    /** {@code have} grew into air that is left for it: a tree's crown, or the free end of a vine. */
    static boolean grewHere(BlockState want, BlockState have) {
        return inCrown(want, have) || HangingVines.grewHere(want, have);
    }

    /** A tree that is asked for stands there already, or its crown, or a vine that may hang there: the site's clearing leaves it alone. */
    public static boolean stands(String want, String have) {
        if (want == null || have == null) return false;
        BlockState w = States.parse(want), h = States.parse(have);
        return grewHere(w, h) || "true".equals(w.property(Tend.GROWN)) && Tend.next(w, h, false).act() == Tend.Act.DONE;
    }
}
