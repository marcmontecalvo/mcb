package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.ClickFace;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.reach.ClickRules;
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
        List<Cell> out = new ArrayList<>();
        for (Cell n : spots(pos, state, world, facts)) {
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

    /** As {@link #propCells}, whether or not there is anything beside them to place the temporary block against. */
    public static List<Cell> spots(Cell pos, String state, WorldView world, BlockFacts facts) {
        List<String> needed = faces(pos, state, world, facts);
        List<Cell> out = new ArrayList<>();
        for (String d : needed) {
            if (facts.of(States.parse(state).name()).gravity() && d.equals("down")) continue; // a gravity block would fall out as a prop
            Cell n = Dirs.add(pos, Dirs.VEC.get(d));
            String ns = world.state(n);
            if (ns == null) continue;
            String id = States.parse(ns).name();
            if (States.REPLACEABLE.contains(id) && !States.FLUIDS.contains(id)) out.add(n);
        }
        return out;
    }

    /** No neighbour that stands has a face whose click gives the state, and a temporary block could. */
    public static boolean faceless(Cell pos, String state, WorldView world, BlockFacts facts) {
        return !faces(pos, state, world, facts).isEmpty();
    }

    /** The sides on which a block would give the face; empty when one that stands does, or none ever would. */
    private static List<String> faces(Cell pos, String state, WorldView world, BlockFacts facts) {
        if (States.supportKind(States.parse(state), facts) != null) return List.of();
        List<String> needed = new ArrayList<>();
        for (String d : Dirs.VEC.keySet()) if (faceWorks(state, d)) needed.add(d);
        for (String d : needed) {
            String n = world.state(Dirs.add(pos, Dirs.VEC.get(d)));
            if ((States.isSolid(n, facts) || States.isScaffolding(n)) && offers(n, state, d) || d.equals("down") && ClickRules.isDust(n)) return List.of();
        }
        return needed;
    }

    /** The block there has the part of its face that takes the click: the side of a slab, or the front of a stair, is only half a side. */
    private static boolean offers(String neighbour, String state, String direction) {
        BlockState n = States.parse(neighbour);
        if (direction.equals("up") || direction.equals("down")) return true;
        String face = OPPOSITE.get(direction);
        boolean step = n.name().endsWith("_stairs") && face.equals(OPPOSITE.get(n.property("facing"))) && "straight".equals(n.property("shape"));
        if (!step && !n.name().endsWith("_slab")) return true;
        String type = n.property(step ? "half" : "type");
        return "double".equals(type) || ClickFace.gives(state, face, "top".equals(type) ? FRACS[1] : FRACS[0]);
    }

    /** Would a click on the face opposite {@code direction}, from the neighbour there, give the state? */
    private static boolean faceWorks(String state, String direction) {
        String face = OPPOSITE.get(direction);
        if (ClickRules.outOfSight(state, face)) return false;
        if (face.equals("up") || face.equals("down")) return ClickFace.gives(state, face, 0.5);
        for (double f : FRACS) if (ClickFace.gives(state, face, f)) return true;
        return false;
    }
}
