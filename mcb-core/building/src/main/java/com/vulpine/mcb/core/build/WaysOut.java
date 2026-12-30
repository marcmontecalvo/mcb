package com.vulpine.mcb.core.build;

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
 * thinking. So a way that was found is kept until a block changes on it, and a search ends where it meets one.
 */
final class WaysOut {
    /** Ways kept: about two for each body of a large crew. */
    private static final int KEPT = 24;
    /** Cells one search looks at: the site is searched toward its nearest edge, so only a real pocket takes this many. */
    static final int LIMIT = 4 * WalkFlood.LIMIT;

    /** A way out, where each of its cells comes in it, and the cells it needs to stay as they are. */
    private record Way(List<Cell> cells, Map<Cell, Integer> at, Set<Cell> needs) {
        static Way of(List<Cell> cells) {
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
            return new Way(List.copyOf(cells), at, needs);
        }

        boolean holdsWith(Set<Cell> placed) {
            for (Cell c : placed) if (needs.contains(c)) return false;
            return true;
        }
    }

    private final Crew crew;
    private final Box room;
    private final Deque<Way> ways = new ArrayDeque<>();

    WaysOut(Crew crew) {
        this.crew = crew;
        this.room = Egress.room(crew);
    }

    /** A block changed: the ways it was part of are looked for again when somebody asks. */
    void changed(Cell c) {
        ways.removeIf(w -> w.needs().contains(c));
    }

    /**
     * The feet cells of a walk from {@code feet} out of the site with the {@code placed} blocks in the world; null when
     * none is found. Every cell looked at goes into {@code seen}, if there is one.
     */
    List<Cell> from(Cell feet, Map<Cell, String> placed, Set<Cell> seen) {
        if (!room.contains(feet)) return List.of(feet);
        List<Way> hold = ways.stream().filter(w -> w.holdsWith(placed.keySet())).toList();
        List<Cell> known = rest(hold, feet);
        if (known != null) return known;
        Predicate<Cell> out = c -> {
            if (seen != null) seen.add(c);
            if (!room.contains(c)) return true;
            for (Way w : hold) if (w.at().containsKey(c)) return true;
            return false;
        };
        List<Cell> found = crew.reach().wayOut(feet, placed, out, LIMIT, this::toEdge);
        if (found == null) return null;
        List<Cell> way = new ArrayList<>(found);
        List<Cell> on = rest(hold, found.getLast());
        if (on != null) way.addAll(on.subList(1, on.size()));
        Way kept = Way.of(way);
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

    /** Steps to the nearest side of the site, at least. */
    private int toEdge(Cell c) {
        int x = Math.min(c.x() - room.min().x(), room.max().x() - c.x()), z = Math.min(c.z() - room.min().z(), room.max().z() - c.z());
        return Math.max(0, Math.min(x, z) + 1);
    }
}
