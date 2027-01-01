package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Whether a body on scaffolding comes down with it when a piece of it is broken, or the block it stands on. */
public final class Footing {
    /** A fall of so many blocks does not hurt. */
    private static final int HARMLESS = 3;

    private Footing() {}

    /**
     * The body with its feet in {@code feet} stands on or hangs in scaffolding that falls with {@code cut}, and further than does no harm. Nine bots of
     * the tower broke the foot of what they stood on and fell to their deaths in one night (live, January 1).
     */
    public static boolean drops(WorldView world, Cell feet, Cell cut) {
        Cell on = States.isScaffolding(world.state(feet)) ? feet : feet.offset(0, -1, 0);
        if (!States.isScaffolding(world.state(on)) || holds(world, on, cut)) return false;
        for (int down = 1; down <= HARMLESS + 1; down++) if (solid(world.state(feet.offset(0, -down, 0)))) return false;
        return true;
    }

    /** The piece still hangs from a column that stands on something with {@code cut} gone: {@link Towers#scaffoldDistance} without it. */
    static boolean holds(WorldView world, Cell piece, Cell cut) {
        return !piece.equals(cut) && holds(world, piece, new HashSet<>(Set.of(cut)));
    }

    /**
     * The scaffolding a body with its feet in {@code feet} stands on or hangs in, and what that hangs from, down to the block that carries it all: with any other gone it still holds.
     * Empty when it stands on no scaffolding.
     */
    public static Set<Cell> leansOn(WorldView world, Cell feet) {
        Cell on = States.isScaffolding(world.state(feet)) ? feet : feet.offset(0, -1, 0);
        Set<Cell> seen = new HashSet<>();
        if (States.isScaffolding(world.state(on))) holds(world, on, seen);
        return seen;
    }

    private static boolean holds(WorldView world, Cell piece, Set<Cell> seen) {
        List<Cell> level = List.of(piece);
        for (int far = 0; far < ScaffoldGame.UNSTABLE && !level.isEmpty(); far++) {
            List<Cell> next = new ArrayList<>();
            for (Cell top : level) {
                for (Cell p = top; seen.add(p); p = p.offset(0, -1, 0)) {
                    for (int[] v : Dirs.FLAT) {
                        Cell n = Dirs.add(p, v);
                        if (!seen.contains(n) && States.isScaffolding(world.state(n))) next.add(n);
                    }
                    Cell under = p.offset(0, -1, 0);
                    String state = world.state(under);
                    if (States.isScaffolding(state)) continue;
                    if (seen.contains(under) || !solid(state)) break;
                    seen.add(under);
                    return true;
                }
            }
            level = next;
        }
        return false;
    }

    private static boolean solid(String state) {
        return state == null || !States.REPLACEABLE.contains(States.parse(state).name()) && !States.isScaffolding(state);
    }
}
