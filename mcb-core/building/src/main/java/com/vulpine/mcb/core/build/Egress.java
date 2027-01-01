package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.scaffold.Towers;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import com.vulpine.mcb.core.world.FixedCells;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Which cells of the site a body can walk out of, and what scaffolding lets it out of one it cannot. A
 * body drops three blocks and climbs one, so an unfinished attic is easily entered and never left: one
 * body stood in it for the rest of the job, every chest and every tower foot out of reach. Answers hold
 * for the world as it is now: one instance per decision.
 */
final class Egress {
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /**
     * How far round a pocket, and how far over or under it, a cell to walk away from is looked for. A mine shaft puts
     * the ground well over the pocket: the planner digs or pillars up to it.
     */
    private static final int BESIDE = 3, HEIGHT = 20;
    /** The most such cells one walk is sent to. */
    private static final int EXITS = 32;

    private final Crew crew;
    private final Box room;
    private final WorldView world;
    private final Map<Cell, String> placed;
    /** The cell outside the room last asked about, and whether no walk leads from it to the site. */
    private Cell askedOf;
    private boolean cutOff;

    Egress(Crew crew) {
        this(crew, Map.of());
    }

    /** As if these blocks were there, or gone: for {@link #climb} only. */
    private Egress(Crew crew, Map<Cell, String> placed) {
        this.crew = crew;
        this.room = room(crew);
        this.world = placed.isEmpty() ? crew.board.world() : Openings.over(crew.board.world(), placed);
        this.placed = placed;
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
        return crew.options.setIn() || !room.contains(from) || crew.waysOut.from(from, Map.of()) != null;
    }

    /** Every cell found so far that no walk leads out from. */
    Set<Cell> pockets() {
        return Set.copyOf(crew.waysOut.pockets());
    }

    /**
     * A body with its feet in {@code feet} is shut in: no walk leads it anywhere ({@link #past}). Independent of the
     * phase: a pit dug while the site is prepared shuts a body in as well as a wall does. Where something is only set
     * into the ground ({@link BuildOptions#setIn}) nobody is: the body came in there by itself, and its next walk leads it out.
     */
    boolean shut(Cell feet) {
        if (crew.options.setIn()) return false;
        if (room.contains(feet)) return !out(feet);
        return cutOff(feet) || crew.reach().wayOut(feet, Set.of(), past(feet)) == null;
    }

    /**
     * A body outside the room that has walked to the end of every walk and come to none that leads to the site: it is in a
     * cave it went into for a drop, say, and there may be plenty of room in there.
     */
    private boolean cutOff(Cell feet) {
        if (feet.equals(askedOf)) return cutOff;
        Set<Cell> seen = pocket(feet);
        askedOf = feet;
        cutOff = seen != null && seen.stream().noneMatch(room::contains);
        return cutOff;
    }

    /**
     * Where a walk from {@code feet} has to get to for the body to have left: out of the room. Outside it every cell
     * is outside the room, so that question is always answered yes and a body in a pit there was never shut in; it
     * has to leave the planner's enclosure radius around it instead, or to come to the room where it is cut off from it.
     */
    Predicate<Cell> past(Cell feet) {
        if (room.contains(feet)) return crew.wide() ? c -> !room.contains(c) || known(c) : c -> !room.contains(c);
        return cutOff(feet) ? room::contains : c -> WalkFlood.pastEnclosure(feet, c);
    }

    /**
     * The crew knows a way out from there: far up a wide site no fall and no walk comes to the edge of it in one search, but the room under the
     * floor has a stair. Two bots stood in a room without a door for half an hour, over such a room (live tower, December 31).
     */
    private boolean known(Cell c) {
        return !crew.waysOut.pockets().contains(c) && crew.waysOut.from(c, Map.of()) != null;
    }

    /**
     * Every cell the body walks to from {@code from}, itself among them; null when that is more than a walk looks at. Of
     * a larger place that is known to have no way out (the space under the floors of a mansion) the part round the body.
     */
    Set<Cell> pocket(Cell from) {
        Set<Cell> seen = walked(from);
        return seen.size() >= WalkFlood.LIMIT && !(room.contains(from) && crew.waysOut.pockets().contains(from)) ? null : seen;
    }

    /**
     * The pocket a body that has to leave ({@link #shut}) is shut into: {@link #pocket}, when there is ground out
     * where it has to get to that it is kept from. Null also when there is none: on an island, or a floor that ends
     * at the site, no walk leaves because there is nowhere to leave to, and nothing shuts a body in.
     */
    Set<Cell> trap(Cell feet) {
        Set<Cell> pocket = pocket(feet);
        return pocket != null && groundPast(feet) ? pocket : null;
    }

    /** A body could stand somewhere just past what it has to leave, at the heights there or well under or over them. */
    private boolean groundPast(Cell feet) {
        Box ring = (room.contains(feet) ? room : round(feet)).grow(1);
        for (int x = ring.min().x(); x <= ring.max().x(); x++) {
            boolean side = x == ring.min().x() || x == ring.max().x();
            int step = side ? 1 : ring.max().z() - ring.min().z(); // between the two sides: only the ends
            for (int z = ring.min().z(); z <= ring.max().z(); z += step) {
                for (int y = ring.min().y() - HEIGHT; y <= ring.max().y() + HEIGHT; y++) {
                    if (standable(new Cell(x, y, z))) return true;
                }
            }
        }
        return false;
    }

    private static Box round(Cell feet) {
        return WalkFlood.enclosure(feet);
    }

    private Set<Cell> walked(Cell from) {
        Set<Cell> seen = new HashSet<>();
        seen.add(from);
        crew.reach().wayOut(from, Set.of(), c -> {
            seen.add(c);
            return false;
        });
        return seen;
    }

    /**
     * Cells beside the pocket that a body stands in and walks away from, the nearest first: what the body's own
     * planner is asked to get to, since it knows of ways that the standing spots do not.
     */
    Set<Cell> exits(Cell feet, Set<Cell> pocket) {
        int low = feet.y(), high = feet.y(), west = feet.x(), east = feet.x(), north = feet.z(), south = feet.z();
        for (Cell c : pocket) {
            low = Math.min(low, c.y());
            high = Math.max(high, c.y());
            west = Math.min(west, c.x());
            east = Math.max(east, c.x());
            north = Math.min(north, c.z());
            south = Math.max(south, c.z());
        }
        List<Cell> stands = new ArrayList<>();
        for (int x = west - BESIDE; x <= east + BESIDE; x++) {
            for (int z = north - BESIDE; z <= south + BESIDE; z++) {
                for (int y = low - HEIGHT; y <= high + HEIGHT; y++) {
                    Cell c = new Cell(x, y, z);
                    if (!pocket.contains(c) && standable(c)) stands.add(c);
                }
            }
        }
        stands.sort(Comparator.comparingLong(feet::distanceSquared).thenComparing(Comparator.naturalOrder()));
        Predicate<Cell> past = past(feet);
        boolean inside = room.contains(feet);
        Set<Cell> out = new LinkedHashSet<>();
        Set<Cell> dead = new HashSet<>();
        for (Cell c : stands) {
            if (out.size() == EXITS) break;
            if (dead.contains(c)) continue;
            if (inside) { // the crew knows its ways out; a search from each would not get to the edge of a wide site
                if (out(c)) out.add(c);
                continue;
            }
            Set<Cell> seen = new HashSet<>();
            seen.add(c);
            boolean leads = past.test(c) || crew.reach().wayOut(c, Set.of(), n -> {
                seen.add(n);
                return past.test(n);
            }) != null || seen.size() >= WalkFlood.LIMIT; // a search that ran out in the open has found room, not a pocket
            if (leads) out.add(c);
            else dead.addAll(seen);
        }
        return out;
    }

    private boolean standable(Cell c) {
        String under = world.state(c.offset(0, -1, 0));
        return under != null && States.isSolid(under, crew.board.facts()) && clear(c) && clear(c.offset(0, 1, 0));
    }

    /**
     * The shortest scaffolding column (bottom up, the nearest of equals) that a body in {@code from},
     * which has no way out, can raise where it walks and leave from the top of; empty when there is none.
     */
    List<Cell> climb(Cell from) {
        Set<Cell> here = walked(from);
        List<Cell> feet = new ArrayList<>(here);
        if (feet.size() == 1) return List.of(); // a body does not build where it stands, and there is nowhere else
        feet.sort(Comparator.comparingLong(from::distanceSquared).thenComparing(Comparator.naturalOrder()));
        List<Cell> column = climb(from, here, feet, toCome(feet, false));
        // where every cell over it is to hold a block yet: the column comes down again for them
        return column.isEmpty() ? climb(from, here, feet, toCome(feet, true)) : column;
    }

    /** The block over somebody's head, one of those that may come out, without which a column leads out of the hole; null when there is none. */
    Cell lid(Cell from, Predicate<Cell> comesOut) {
        for (Cell p : new TreeSet<>(walked(from))) {
            Cell c = p.offset(0, 2, 0);
            if (!clear(c) && comesOut.test(c) && !new Egress(crew, Map.of(c, BlockState.AIR)).climb(from).isEmpty()) return c;
        }
        return null;
    }

    private List<Cell> climb(Cell from, Set<Cell> here, List<Cell> feet, Set<Cell> open) {
        Set<Cell> reserved = FixedCells.copyOf(crew.reserved()).but(open, Set.of());
        for (int high = 1; high <= Towers.MAX_TOWER; high++) {
            for (Cell foot : feet) {
                Cell top = foot.offset(0, high, 0);
                List<Cell> column = Towers.column(top, world, crew.board.facts(), reserved);
                if (whole(column, foot, high) && leaves(top, here) && frees(from, column)) return column;
            }
        }
        return List.of();
    }

    /** From the foot to the top, what is to be put up and the scaffolding that stands there already. */
    private boolean whole(List<Cell> column, Cell foot, int high) {
        if (column.isEmpty()) return false;
        for (int up = 0; up < high; up++) {
            Cell c = foot.offset(0, up, 0);
            if (!column.contains(c) && !States.isScaffolding(world.state(c))) return false;
        }
        return true;
    }

    /**
     * The open cells over these that are to hold water or lava, and with {@code blocks} those that are to hold anything: a column stands there as
     * well as in air, and is gone before they are filled.
     */
    private Set<Cell> toCome(List<Cell> feet, boolean blocks) {
        Set<Cell> out = new HashSet<>();
        for (Cell foot : feet) {
            for (int up = 0; up <= Towers.MAX_TOWER; up++) {
                Cell c = foot.offset(0, up, 0);
                int i = crew.board.index(c);
                if (i >= 0 && (blocks ? clear(c) : States.FLUIDS.contains(States.parse(crew.board.target(i)).name()))) out.add(c);
            }
        }
        return out;
    }

    /**
     * With the column up, the walk the shut-in test makes ({@link #shut}) gets out from {@code from}: the column goes
     * up where that test is answered. A column the walk does not leave by leaves the body as shut in as before, and
     * the next one goes up beside it.
     */
    private boolean frees(Cell from, List<Cell> column) {
        Map<Cell, String> placed = new HashMap<>(this.placed);
        for (Cell c : column) placed.put(c, ReachWork.SCAFFOLD);
        return room.contains(from) ? crew.waysOut.from(from, placed) != null : crew.reach().wayOut(from, placed, past(from)) != null;
    }

    /** A cheap first look: from the top of a column a body can step up, across or down to some cell it can walk out from. */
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
        String s = world.state(c);
        return s != null && !States.isSolid(s, crew.board.facts()) && !States.FLUIDS.contains(States.parse(s).name());
    }
}
