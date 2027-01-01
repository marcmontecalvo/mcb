package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The ways out of the site the crew knows. Whether a body can leave where it stands is asked of every block it places
 * and of every stand it might walk to. On a site 170 blocks wide a search from the middle came to its limit before it
 * came to the edge, so that each body there counted as shut in, and each answer cost a tick of the whole crew's
 * thinking. So a way that was found is kept until a block changes on it, and a search ends where it meets one. So is a
 * place with no way out, a roof say that is only reached by scaffolding: a block that changes there makes the crew look
 * from that block on, not over the whole roof again.
 */
final class WaysOut {
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** Ways kept: about two for each body of a large crew. */
    private static final int KEPT = 24;
    /** Of the cells of a tall site one in so many is a place to stand, at most: a place without a way out is all looked at once, and remembered. */
    private static final int ROOM_FOR_ONE = 16;
    /** Cells one search looks at at least: the site is searched toward its nearest edge, so only a place with no way out takes this many (the upper floors of a mansion before its stairs are in), and that is remembered. */
    static final int LIMIT = 16 * WalkFlood.LIMIT;
    private static final int MOST = 400_000;
    /** A step down counts for so many: from one floor's stairs the search goes on to the next ones at once. */
    private static final int DOWN = 2;
    /** Ticks until a crew looks again for a column out of a place that had none. */
    private static final long COLUMN_AGAIN = 200;

    /** A way out, where each of its cells comes in it, and the cells it needs to stay as they are; {@code unseen}: it ends at land that is not loaded. */
    private record Way(List<Cell> cells, Map<Cell, Integer> at, Set<Cell> needs, boolean unseen) {
        static Way of(List<Cell> cells, boolean unseen) {
            Map<Cell, Integer> at = new HashMap<>();
            Set<Cell> needs = new HashSet<>();
            for (int i = 0; i < cells.size(); i++) {
                Cell c = cells.get(i), next = cells.get(Math.min(i + 1, cells.size() - 1));
                at.put(c, i);
                int low = Math.min(c.y(), next.y()) - 2, high = Math.max(c.y(), next.y()) + 3;
                for (int y = low; y <= high; y++) {
                    needs.add(new Cell(c.x(), y, c.z()));
                    needs.add(new Cell(next.x(), y, next.z()));
                }
            }
            return new Way(List.copyOf(cells), at, needs, unseen);
        }

        boolean holdsWith(Set<Cell> placed) {
            for (Cell c : placed) if (needs.contains(c)) return false;
            return true;
        }
    }

    private final Crew crew;
    private final Box room;
    /** Where a body stands on the ground round the site. */
    private final int ground;
    private final int limit;
    private final Deque<Way> ways = new ArrayDeque<>();
    /** Every cell found to have no way out: a walk from any of them stays among them. */
    private final Set<Cell> shut = new HashSet<>();
    /** The blocks that changed beside {@link #shut} since it was looked into. */
    private final Set<Cell> changed = new HashSet<>();
    /** Up to when nobody looks again for a column of scaffolding to leave by, by where the body stands. */
    private final Map<Cell, Long> noColumn = new HashMap<>();

    /** A step falls {@link ReachWork#MAX_DROP} blocks at most, with head room over it. */
    private static final int FALL = ReachWork.MAX_DROP + 3;

    WaysOut(Crew crew) {
        this.crew = crew;
        this.room = Egress.room(crew);
        this.ground = Site.of(crew.board.template(), crew.options.margin()).groundY() + 1;
        this.limit = (int) Math.max(LIMIT, Math.min(MOST, room.volume() / ROOM_FOR_ONE));
    }

    /** A block changed: the ways it was part of are looked for again when somebody asks. */
    void changed(Cell c) {
        ways.removeIf(w -> w.needs().contains(c));
        if (!shut.isEmpty() && !beside(c).isEmpty()) changed.add(c);
    }

    /** The cells without a way out from which a step may lead where it did not before this block changed. */
    private List<Cell> beside(Cell c) {
        List<Cell> out = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -FALL; dy <= FALL; dy++) {
            Cell n = c.offset(dx, dy, dz);
            if (shut.contains(n)) out.add(n);
        }
        return out;
    }

    private Set<Cell> beside(Set<Cell> blocks) {
        Set<Cell> out = new HashSet<>();
        for (Cell c : blocks) out.addAll(beside(c));
        return out;
    }

    /** Every cell known to have no way out, as things are now. */
    Set<Cell> pockets() {
        if (changed.isEmpty()) return shut;
        Set<Cell> from = beside(changed);
        changed.clear();
        Set<Cell> seen = new HashSet<>();
        Cell out = crew.reach().beyond(from, Map.of(), shut, limit, c -> {
            seen.add(c);
            return leads(c);
        });
        if (out == null && seen.size() < limit) {
            shut.addAll(seen);
        } else { // some of them have a way now: which ones is looked for when somebody asks
            shut.clear();
            noColumn.clear();
        }
        return shut;
    }

    /** The cell is outside, on a known way there, or at the edge of what is loaded. */
    private boolean leads(Cell c) {
        return !room.contains(c) || unseen(c) || ways.stream().anyMatch(w -> w.at().containsKey(c));
    }

    /**
     * Land beside the cell is not loaded: whether a way leads out there nobody can say yet. Right after a start of the server the bots looked
     * for a way out, came to none, and counted as shut in for good (live base, January 1).
     */
    private boolean unseen(Cell c) {
        for (int[] d : SIDES) if ((c.x() + d[0] >> 4 != c.x() >> 4 || c.z() + d[1] >> 4 != c.z() >> 4) // land is loaded by the chunk
            && crew.board.world().state(c.offset(d[0], 0, d[1])) == null) return true;
        return false;
    }

    /** Whether to look for a column of scaffolding that leads out from here; one that was not there comes no sooner than this. */
    boolean columnWorthLooking(Cell feet, long tick) {
        return !pockets().contains(feet) || tick >= noColumn.getOrDefault(feet, Long.MIN_VALUE);
    }

    /** A block over somebody's head comes out: a column may lead out of where none did. */
    void mayClimb() {
        noColumn.clear();
    }

    void noColumn(Cell feet, long tick) {
        noColumn.put(feet, tick + COLUMN_AGAIN);
    }

    /**
     * The feet cells of a walk from {@code feet} out of the site with the {@code placed} blocks in the world; null when
     * none is found; of a place that is known to have none only its first and last cell.
     */
    List<Cell> from(Cell feet, Map<Cell, String> placed) {
        if (!room.contains(feet)) return List.of(feet);
        ways.removeIf(w -> w.unseen() && !unseen(w.cells().getLast())); // the land is there now
        Set<Cell> dead = pockets();
        Set<Cell> beside = placed.isEmpty() ? Set.of() : beside(placed.keySet());
        if (dead.contains(feet)) {
            // only over the new blocks: up a column of scaffolding, say. From the first cell past them it is a question of its own, whose
            // answer is kept: each block a body might break asked it anew of a whole tower, and it stood thinking for good
            Cell out = beside.isEmpty() ? null : crew.reach().beyond(beside, placed, dead, limit,
                c -> leads(c) || !dead.contains(c) && !placed.containsKey(c) && from(c, Map.of()) != null);
            return out == null ? null : List.of(feet, out);
        }
        List<Way> hold = ways.stream().filter(w -> w.holdsWith(placed.keySet())).toList();
        List<Cell> known = rest(hold, feet);
        if (known != null) return known;
        Set<Cell> looked = new HashSet<>();
        Predicate<Cell> out = c -> {
            looked.add(c);
            return !room.contains(c) || unseen(c) || hold.stream().anyMatch(w -> w.at().containsKey(c));
        };
        List<Cell> found = crew.reach().wayOut(feet, placed, out, limit, this::toGo, beside.isEmpty() ? dead : Set.of());
        if (found == null) {
            // with a block that is not there yet it says nothing of the place as it is
            if (placed.isEmpty() && looked.size() < limit) {
                shut.addAll(looked);
                shut.add(feet);
            }
            return null;
        }
        List<Cell> way = new ArrayList<>(found);
        List<Cell> on = rest(hold, found.getLast());
        if (on != null) way.addAll(on.subList(1, on.size()));
        Way kept = Way.of(way, room.contains(way.getLast()));
        // one that leads over the block to be placed is none yet, and what works an iron door may be anywhere round it
        if (kept.holdsWith(placed.keySet()) && way.stream().noneMatch(this::ironDoor)) {
            ways.addFirst(kept);
            while (ways.size() > KEPT) ways.removeLast();
        }
        return way;
    }

    private static List<Cell> rest(List<Way> ways, Cell c) {
        for (Way w : ways) {
            Integer at = w.at().get(c);
            if (at != null) return w.cells().subList(at, w.cells().size());
        }
        return null;
    }

    private boolean ironDoor(Cell c) {
        String state = crew.board.world().state(c);
        return state != null && BlockState.name(state).equals("minecraft:iron_door");
    }

    /**
     * What is still to go to the nearest side of the site. High up that is no matter: the way out is at the foot of the stairs, and a search
     * that went by the side of the site too looked at all of each floor on the way down.
     */
    private int toGo(Cell c) {
        int high = c.y() - ground - Trips.FLOOR;
        return high <= 0 ? toEdge(c) : DOWN * high + (room.max().x() - room.min().x() + room.max().z() - room.min().z()) / 4 + 1;
    }

    private int toEdge(Cell c) {
        int x = Math.min(c.x() - room.min().x(), room.max().x() - c.x()), z = Math.min(c.z() - room.min().z(), room.max().z() - c.z());
        return Math.max(0, Math.min(x, z) + 1);
    }
}
