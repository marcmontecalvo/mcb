package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.BlockFacts;
import com.vulpine.mcb.core.build.rules.ClickFace;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Temporary blocks that give a placement the face it needs. */
public final class Props {
    /** Side clicks are tried at a quarter and three quarters up the face: bottom and top halves. */
    private static final double[] FRACS = {0.25, 0.75};
    private static final Map<String, String> OPPOSITE = Map.of(
        "up", "down", "down", "up", "north", "south", "south", "north", "east", "west", "west", "east");

    private Props() {}

    /**
     * Empty neighbour cells where a temporary block would give a face whose click produces
     * {@code state}, when no currently solid neighbour can (e.g. two hoppers facing each other, or a
     * top slab with only a floor below). Empty when an existing neighbour already provides a valid
     * click face, or when {@code state} requires permanent support (breaking the temporary block
     * would drop it).
     */
    public static List<Cell> propCells(Cell pos, String state, WorldView world, BlockFacts facts) {
        BlockState s = States.parse(state);
        BlockFacts.Fact fact = facts.of(s.name());
        if (States.supportKind(s, facts) != null) return List.of();
        List<String> needed = new ArrayList<>();
        for (String d : Dirs.VEC.keySet()) if (faceWorks(state, d)) needed.add(d);
        if (needed.isEmpty()) return List.of();
        for (String d : needed) {
            String n = world.state(Dirs.add(pos, Dirs.VEC.get(d)));
            if (States.isSolid(n, facts) || States.isScaffolding(n)) return List.of();
        }
        List<Cell> out = new ArrayList<>();
        for (String d : needed) {
            if (fact.gravity() && d.equals("down")) continue; // a gravity block would fall out as a prop
            Cell n = Dirs.add(pos, Dirs.VEC.get(d));
            String ns = world.state(n);
            if (ns == null) continue;
            String id = States.parse(ns).name();
            if (!States.REPLACEABLE.contains(id) || States.FLUIDS.contains(id)) continue;
            for (int[] v : Dirs.NEIGHBOURS) {
                String beside = world.state(Dirs.add(n, v));
                if (States.isSolid(beside, facts) || States.isScaffolding(beside)) {
                    out.add(n);
                    break;
                }
            }
        }
        return out;
    }

    /** Would a click on the face opposite {@code direction}, from the neighbour there, give the state? */
    private static boolean faceWorks(String state, String direction) {
        String face = OPPOSITE.get(direction);
        if (face.equals("up") || face.equals("down")) return ClickFace.gives(state, face, 0.5);
        for (double f : FRACS) if (ClickFace.gives(state, face, f)) return true;
        return false;
    }
}
