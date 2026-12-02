package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.scaffold.Towers;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Which cells of the site a body can walk out of, and what scaffolding lets it out of one it cannot. A
 * body drops three blocks and climbs one, so an unfinished attic is easily entered and never left: one
 * body stood in it for the rest of the job, every chest and every tower foot out of reach. Answers hold
 * for the world as it is now: one instance per decision.
 */
final class Egress {
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final Crew crew;
    private final Box room;
    /** Cells found to have no way out: all that a walk from one of them reaches. */
    private final Set<Cell> shut = new HashSet<>();
    /** Cells on a way out that was found. */
    private final Set<Cell> open = new HashSet<>();

    Egress(Crew crew) {
        this.crew = crew;
        this.room = room(crew);
    }

    /**
     * The house and the room round it that scaffolds use, not the whole watch box: that also reaches the
     * hill dirt site prep may cut, and a walk out of it ran off the edge of the ground in a small yard.
     */
    static Box room(Crew crew) {
        return BuildBoard.watchBox(crew.board.template(), BuildJob.SCAFFOLD_ROOM);
    }

    /** A body with its feet in {@code from} can walk out of the site. */
    boolean out(Cell from) {
        if (!room.contains(from) || open.contains(from)) return true;
        if (shut.contains(from)) return false;
        Set<Cell> seen = new HashSet<>();
        seen.add(from);
        List<Cell> way = crew.reach().wayOut(from, Set.of(), c -> {
            seen.add(c);
            return !room.contains(c);
        });
        if (way == null) shut.addAll(seen);
        else open.addAll(way);
        return way != null;
    }

    /**
     * A body with its feet in {@code feet} is shut in: no walk leads it anywhere. In the room that is "no way out of
     * the room" ({@link #out}). Outside it every cell is outside the room, so that question is always answered yes
     * and a body in a pit there was never shut in; it asks for a walk that leaves the ground round it instead.
     * Independent of the phase: a pit dug while the site is prepared shuts a body in as well as a wall does.
     */
    boolean shut(Cell feet) {
        if (room.contains(feet)) return !out(feet);
        Box round = new Box(feet, feet).grow(BuildJob.SCAFFOLD_ROOM + 1);
        return crew.reach().wayOut(feet, Set.of(), c -> !round.contains(c)) == null;
    }

    /**
     * The shortest scaffolding column (bottom up, the nearest of equals) that a body in {@code from},
     * which has no way out, can raise where it walks and leave from the top of; empty when there is none.
     */
    List<Cell> climb(Cell from) {
        Set<Cell> here = new HashSet<>();
        here.add(from);
        crew.reach().wayOut(from, Set.of(), c -> {
            here.add(c);
            return false;
        });
        List<Cell> feet = new ArrayList<>(here);
        if (feet.size() == 1) return List.of(); // a body does not build where it stands, and there is nowhere else
        feet.sort(Comparator.comparingLong(from::distanceSquared).thenComparing(Comparator.naturalOrder()));
        for (int high = 1; high <= Towers.MAX_TOWER; high++) {
            for (Cell foot : feet) {
                Cell top = foot.offset(0, high, 0);
                List<Cell> column = Towers.column(top, crew.board.world(), crew.board.facts(), crew.reserved());
                if (column.size() == high && leaves(top, here)) return column;
            }
        }
        return List.of();
    }

    /** From the top of a column a body can step up, across or down to some cell it can walk out from. */
    private boolean leaves(Cell top, Set<Cell> here) {
        for (int[] d : SIDES) {
            Cell n = top.offset(d[0], 1, d[1]);
            if (!clear(n)) continue;
            boolean up = clear(n.offset(0, 1, 0)) && clear(top.offset(0, 2, 0));
            for (int drop = -1; drop <= ReachWork.MAX_DROP && clear(n); drop++, n = n.offset(0, -1, 0)) {
                if (clear(n.offset(0, -1, 0)) || drop < 0 && !up) continue;
                if (!here.contains(n) && out(n)) return true;
            }
        }
        return false;
    }

    private boolean clear(Cell c) {
        String s = crew.board.world().state(c);
        return s != null && !States.isSolid(s, crew.board.facts()) && !States.FLUIDS.contains(States.parse(s).name());
    }
}
