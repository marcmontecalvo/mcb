package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.reach.Batch;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What of the site a body that comes from outside walks to, found once for the crew. Late in a wide build the few cells
 * that are ready lie at the far ends of it, and each body looked for its own walk to each of them over the whole site:
 * four fifths of its time it stood thinking. A body that can leave the site ({@link WaysOut}) gets to all of this, since
 * it can walk out and in again; its walk is no longer than that, and it is the navigator that finds it.
 *
 * <p>It is as old as {@link #EVERY} ticks at most. A cell that has come into reach since is looked for by the body
 * itself; whoever sets out on a walk that has been closed since is told ({@link #closed}).
 */
final class SiteWalks {
    static final long EVERY = 100;
    /** It is made anew, without the ways that are closed since, after this many ticks and one for so many of its cells. */
    private static final int ANEW = 300, CELLS = 50;
    /** Blocks round the site that a walk from one part of it to another may take. */
    private static final int ROUND = 32;
    /**
     * Cells of the map: more than all the ground and floors of a site of 170 by 140, and for a tower as many as its floors have. On a site that
     * has more, each body looks for itself: with its twentieth floor the live tower came to that, and each look cost three times as much.
     */
    private static final int LEAST = 3 * Batch.FAR, MOST = 1_000_000, ROOM_FOR_ONE = 4;

    /** What is this much higher or lower is on another floor. */
    private static final int STOREY = 3;

    /** A place one only gets down from (a roof, a ledge) is no wider than this: what lies further off is not on it. */
    private static final int LEDGE = 48;

    /** Cells to look at round one for the step to its neighbour. */
    private static final int NEXT_TO = 60;

    /** Steps over open floor within which a body's own search has come to everything: 2,500 cells are about so many steps each way. */
    private static final int SEARCHED = 35;

    private final Crew crew;
    private final Box within;
    private WalkFlood steps;
    private Map<Integer, List<Cell>> levels;
    /** The site has more cells than {@link #MOST}. */
    private boolean tooMany;
    private final Set<Cell> changed = new HashSet<>();
    /** Every block that changed since the map was made. */
    private final Set<Cell> built = new HashSet<>();
    private final int most;
    private long since, made;

    SiteWalks(Crew crew) {
        this.crew = crew;
        this.within = Egress.room(crew).grow(ROUND);
        this.most = (int) Math.max(LEAST, Math.min(MOST, Egress.room(crew).volume() / ROOM_FOR_ONE));
    }

    void changed(Cell c) {
        if (!within.contains(c)) return;
        changed.add(c);
        built.add(c);
    }

    /**
     * The map's way from one to the other leads over blocks that closed it since: the map grows by new ways and keeps the old ones. Then it is
     * made anew on the next ask. Whoever set out all the same searched for a way there until his search was out of nodes.
     */
    boolean closed(Cell from, Cell to) {
        List<Cell> way = built.isEmpty() ? null : across(from, to);
        if (way == null) return false;
        for (int i = 1; i < way.size(); i++) {
            Cell a = way.get(i - 1), b = way.get(i);
            if (!touched(a, b) || crew.reach().around(a, NEXT_TO).cost(b) >= 0) continue;
            // round a block on open floor he finds a way by himself
            if (crew.reach().around(from, WalkFlood.LIMIT).cost(to) >= 0) return false;
            renew();
            return true;
        }
        return false;
    }

    private boolean touched(Cell a, Cell b) {
        for (int y = Math.min(a.y(), b.y()) - 2; y <= Math.max(a.y(), b.y()) + 3; y++) {
            if (built.contains(new Cell(a.x(), y, a.z())) || built.contains(new Cell(b.x(), y, b.z()))) return true;
        }
        return false;
    }

    /** What has changed counts at once: there is a new way. */
    void renew() {
        forget();
    }

    /** What has changed is added on the next ask. Made anew for each scaffold somebody finished, the map took an eighth of the base's server (December 31). */
    void soon() {
        if (steps != null) since = Long.MIN_VALUE / 2;
    }

    /** From now on it may be asked at {@code tick}. */
    void at(long tick) {
        if (!changed.isEmpty() && tick - since >= EVERY) {
            if (steps == null || tick - made >= ANEW + steps.size() / CELLS) {
                forget();
            } else {
                steps = crew.reach().grown(steps, List.copyOf(changed), most);
                tooMany = steps == null;
                levels = null;
                changed.clear();
                since = tick;
            }
        }
        if (steps == null && !tooMany) since = made = tick;
    }

    /**
     * The steps from {@code from} to {@code to}, at least when they are on one floor; {@link Batch#NEVER} when no walk leads there, -1 when that is
     * not known. A body that can walk out, and from there back to where it is, gets to what one from outside gets to, and to nothing else.
     */
    int walk(Cell from, Cell to) {
        List<Cell> way = crew.waysOut.from(from, Map.of());
        if (way == null) { // it stays where there is no way out from, and gets to nothing that has one
            Set<Cell> shut = crew.waysOut.pockets();
            return shut.contains(from) && !shut.contains(to) ? Batch.NEVER : -1;
        }
        boolean abroad = !within.contains(way.getLast()); // out on an errand: it comes back over the ground round the site
        if (!mapped(way.getLast()) || !abroad && steps.cost(way.getLast()) < 0) return -1;
        int there = steps.cost(to), here = steps.cost(from);
        int flat = Math.abs(from.x() - to.x()) + Math.abs(from.z() - to.z());
        if (there < 0) return within.contains(to) && (abroad || here >= 0 || flat > LEDGE) ? Batch.NEVER : -1;
        if (here < 0) { // on a ledge it drops off and does not get back up to, say: it goes on from where its way out comes to the map
            for (int i = 1; i < way.size(); i++) if (steps.cost(way.get(i)) >= 0) return Math.max(flat, i + between(way.get(i), to));
            return Math.max(flat, way.size() + there);
        }
        return Math.max(flat, between(from, to));
    }

    /** What it takes at least from one cell of the map to another. */
    private int between(Cell from, Cell to) {
        // to another floor it is the way to the stairs and from there: two cells one over the other are as far from outside, and not near
        if (Math.abs(from.y() - to.y()) > STOREY) return steps.joined(from, to);
        return Math.abs(steps.cost(to) - steps.cost(from));
    }

    /**
     * As {@link #walk}, for one whose own search ({@link WalkFlood#LIMIT}) did not come to {@code to}: over open floor it would have, so what lies
     * this near is behind a wall, and the way there goes back to where the two ways from outside part. Taken for next door because both are as
     * far from outside, such stands cost the base's bots walks of 2,000 ticks for a block each (the live base in the simulator, December 31).
     */
    int reckoned(Cell from, Cell to) {
        int least = walk(from, to);
        if (least < 0 || Math.abs(from.x() - to.x()) + Math.abs(from.z() - to.z()) > SEARCHED) return least;
        return Math.max(least, steps.joined(from, to));
    }

    /** The cells of the map at this height, in cell order. */
    List<Cell> level(int y) {
        if (steps == null) return List.of();
        if (levels == null) {
            levels = new HashMap<>();
            for (Cell c : steps.costs().keySet()) levels.computeIfAbsent(c.y(), k -> new ArrayList<>()).add(c);
        }
        return levels.getOrDefault(y, List.of());
    }

    boolean known(Cell c) {
        return steps != null && steps.cost(c) >= 0;
    }

    /** There is a map of the site, made from {@code edge} on when there was none; none is made from outside of it. */
    private boolean mapped(Cell edge) {
        if (steps == null && !tooMany && within.contains(edge)) {
            steps = crew.reach().inside(edge, within, most);
            tooMany = steps == null;
            changed.clear();
            built.clear();
        }
        return steps != null;
    }

    /** The cells of a short walk from {@code from} to {@code to} on the map, or null when they are not both on it. */
    List<Cell> across(Cell from, Cell to) {
        List<Cell> out = crew.waysOut.from(from, Map.of());
        return out != null && mapped(out.getLast()) ? steps.between(from, to) : null;
    }

    /**
     * The cells of a walk from {@code from} to {@code to}: the short one, else out of the site as far as need be and in again, or null when the
     * crew knows none. Not the shortest one, but there without a search: one over all the floors of a tower takes a second.
     */
    List<Cell> way(Cell from, Cell to) {
        List<Cell> out = crew.waysOut.from(from, Map.of());
        if (out == null || !mapped(out.getLast())) return null;
        List<Cell> across = steps.between(from, to);
        if (across != null) return across;
        List<Cell> in = steps.route(to);
        if (in == null) return null;
        List<Cell> back = steps.route(out.getLast());
        if (back == null) return null;
        List<Cell> all = new ArrayList<>(out);
        // over the ground from where it comes out to where the crew's walks start, unless the two meet before
        for (int i = back.size() - 2; i >= 0; i--) all.add(back.get(i));
        Map<Cell, Integer> last = new HashMap<>();
        for (int i = 0; i < in.size(); i++) last.put(in.get(i), i);
        for (int i = 0; i < all.size(); i++) {
            Integer on = last.get(all.get(i));
            if (on == null) continue;
            List<Cell> way = new ArrayList<>(all.subList(0, i));
            way.addAll(in.subList(on, in.size()));
            return way;
        }
        return null;
    }

    /** The cells of a walk from outside to each place of the map {@code to} names; null when there is no map from {@code edge}. */
    Set<Cell> routes(Cell edge, Predicate<Cell> to) {
        if (!mapped(edge)) return null;
        Set<Cell> out = new HashSet<>();
        for (Cell c : steps.costs().keySet()) {
            if (!to.test(c) || out.contains(c)) continue;
            List<Cell> way = steps.route(c);
            if (way != null) out.addAll(way);
        }
        return out;
    }

    private void forget() {
        steps = null;
        levels = null;
        tooMany = false;
    }
}
