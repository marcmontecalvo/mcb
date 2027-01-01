package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.scaffold.Cleanup;
import com.vulpine.mcb.core.build.scaffold.ScaffoldGame;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The scaffolding that may come down while the last few details are still in somebody's hands. Whoever has nothing to do
 * takes it down meanwhile, but none that a teammate needs: what stands within reach of the work stays, and so does what
 * the ways from outside to the places round it, to the chests, and from every body out of the house go over. A tower at one end of the
 * roof may be the only way up to a chimney at the other.
 *
 * <p>The ways are found once and hold until a block of one of them changes or there is other work.
 */
final class LastWays {
    /** With no more than this left of the details the scaffolds nobody needs begin to come down. */
    static final int LAST_FEW = 8;
    /**
     * The same on a wide site, doors, second candles and all: the tower's last dozen blocks and 37 doors kept 12,000 scaffolds standing for hours (live,
     * December 31), and with the 70 candles and snow layers that wait for the last block it was too many again (January 1).
     */
    static final int LAST_OF_MANY = 300;

    /**
     * On a wide site they are not looked for more often than this (ticks): it takes the walks to hundreds of boxes, and every door somebody
     * went through was a reason to do it again. The tower's server ran at 15 ticks a second (live, January 1).
     */
    static final int EVERY = 400;
    /** The ways to the work and to the boxes are looked for no more often than this on a wide site: with all ten on the move the server stood still for seconds each time. */
    private static final int MAPPED = 1_200;
    private long mapped = Long.MIN_VALUE / 2;
    /** In the clean-up, where nothing else is left to do: each who has climbed down sets some more of them free. */
    private static final int EVERY_LAST = 100;
    /** Found the same so often, they are what stays. */
    private static final int SAME = 3;
    private int same;

    private final Crew crew;
    private Set<Cell> work = Set.of();
    /** The cells the ways go through and stand on, with what is in them; null when no ways are known. */
    private Map<Cell, String> ways;
    private long found = Long.MIN_VALUE / 2;
    /** On a wide site: the scaffolding as it stood at the last look with how far each piece hangs from its column, and with it all else that is temporary. */
    private Map<Cell, Integer> hangs = Map.of();
    private Set<Cell> looked = Set.of();
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    LastWays(Crew crew) {
        this.crew = crew;
    }

    /** The roots of what nobody needs for {@code left}; none while it is not known how the crew gets there. */
    List<Cell> spare(Collection<Cell> left, Set<Cell> held, long tick) {
        if (left.isEmpty() || left.size() > (crew.wide() ? LAST_OF_MANY : LAST_FEW) || crew.board.scaffolds().isEmpty()) return List.of();
        clearing = false;
        // who climbed down meanwhile needs his way no longer, and who went up another one does
        if (crew.wide() && old(tick)) lookOut(tick);
        boolean anew = !holds(left) && (!crew.wide() || tick - mapped >= MAPPED);
        if (anew) {
            mapped = tick;
            find(left);
        }
        Set<Cell> used = new HashSet<>(ways == null ? Set.of() : ways.keySet());
        for (List<Cell> out : outs) for (Cell c : out) used.addAll(List.of(c, c.offset(0, -1, 0)));
        used.addAll(held);
        List<Cell> spare = ways == null ? List.of() : crew.wide() ? cutFree(left, used) : CleanupTasks.clearOf(crew.board, left, used);
        if (anew && crew.wide()) {
            crew.ctx.hub().emit(crew.jobId, "job_last_ways", Map.of("left", left.size(), "ways", ways == null ? -1 : ways.size(), "held", held.size(),
                "scaffolds", crew.board.scaffolds().size(), "stood_on", crew.trails.cells().size(), "spare", spare.size()));
        }
        return spare;
    }

    /**
     * On a wide site all scaffolds hang together in a few large structures, and one way up a structure kept all of it: 4,900 of the tower's for 80
     * cells (live, January 1). Of each only the cells of a way stay, those near the work, those with
     * somebody on them, and what these stand on and hang from.
     */
    private List<Cell> cutFree(Collection<Cell> left, Set<Cell> used) {
        Map<Cell, List<Cell>> boxes = CleanupTasks.boxes(left);
        Set<Cell> stay = new HashSet<>();
        for (Cell c : hangs.keySet()) if (used.contains(c) || nearOne(boxes, c)) holdUp(c, stay);
        for (Cell c : crew.stoodOn()) if (hangs.containsKey(c)) holdUp(c, stay); // on his way up to a block in the air
        for (Cell c : crew.trails.cells()) if (hangs.containsKey(c)) holdUp(c, stay); // and the way he came by
        // what went up since the last look is somebody's, and so is what it stands on and hangs from
        for (Cell c : crew.board.scaffolds().keySet()) if (!looked.contains(c)) {
            Cell below = c.offset(0, -1, 0);
            if (hangs.containsKey(below)) holdUp(below, stay);
            else for (int[] d : SIDES) if (hangs.containsKey(c.offset(d[0], 0, d[1]))) holdUp(c.offset(d[0], 0, d[1]), stay);
        }
        List<Cell> spare = crew.board.scaffolds().keySet().stream().filter(c -> looked.contains(c) && !stay.contains(c) && !used.contains(c) && !nearOne(boxes, c)).toList();
        return spare.isEmpty() ? List.of() : Cleanup.actions(crew.board.template(), crew.board.world(), spare);
    }

    /** The scaffolding cell and all it hangs from, down to the one that stands on something. */
    private void holdUp(Cell cell, Set<Cell> stay) {
        for (Cell c = cell; c != null && stay.add(c); ) {
            Cell below = c.offset(0, -1, 0), next = hangs.containsKey(below) ? below : null;
            int far = hangs.getOrDefault(c, 0);
            if (next == null && far > 0) for (int[] d : SIDES) {
                Cell n = c.offset(d[0], 0, d[1]);
                if (hangs.getOrDefault(n, ScaffoldGame.UNSTABLE) == far - 1) next = n;
            }
            c = next;
        }
    }

    /** The ways may be others by now. */
    boolean old(long tick) {
        return tick - found >= (clearing ? EVERY_LAST : EVERY);
    }

    /** In the clean-up of a wide site all scaffolds may go but for those a teammate needs to get down by: who needs which as of now. */
    void look(long tick) {
        clearing = true;
        if (!old(tick)) return;
        Map<String, Set<Cell>> before = Map.copyOf(needed);
        lookOut(tick);
        same = needed.equals(before) ? same + 1 : 0;
    }

    private boolean clearing;

    /** Where the body's way out ends; null when it needs no scaffold to get there, or has none. */
    Cell down(String id) {
        return needed.getOrDefault(id, Set.of()).isEmpty() ? null : wayOf.get(id).getLast();
    }

    /** The way out of each, from where it is. */
    private final Map<String, List<Cell>> wayOf = new HashMap<>();

    private void lookOut(long tick) {
        found = tick;
        looked = Set.copyOf(crew.board.scaffolds().keySet());
        hangs = Cleanup.hangs(crew.board.world(), looked);
        outs = out();
    }

    /** Everybody's way out as of the last look. */
    private List<List<Cell>> outs = List.of();

    /** The body gets out of the site by way of this piece, or that stands on it. */
    boolean needs(String id, Cell c) {
        List<Cell> way = wayOf.get(id);
        Body body = crew.members().get(id);
        if (body == null) return false;
        if (beyond(id).contains(c)) return true;
        if (way == null) return false;
        int at = way.indexOf(body.pose().cell());
        if (at > 0) { // what is behind it on its way it needs no more
            wayOf.put(id, way.subList(at, way.size()));
            needed.put(id, standsOn(wayOf.get(id)));
        }
        return needed.get(id).contains(c);
    }

    /** What a body needs to get out by from where its walk begins and ends, or from where it has come to off the way it was last seen to have, and when that was found. */
    private record Beyond(List<Cell> ends, long at, Set<Cell> needs) {}

    private final Map<String, Beyond> beyond = new HashMap<>();

    /**
     * The scaffolds the body gets out by from where it walks to. Down to a terrace one drops, and while a bot was on his way there another took the
     * one column down that leads on from it: three of the tower's ten bots sat on such ledges for minutes (live, January 1).
     */
    private Set<Cell> beyond(String id) {
        if (!crew.wide()) return Set.of();
        Crew.Walking walk = crew.walking(id);
        Cell box = crew.errand(id), feet = crew.members().get(id).pose().cell();
        List<Cell> ends = walk != null ? List.of(walk.from(), walk.stand()) : box != null ? List.of(feet, box) : List.of(feet);
        Beyond known = beyond.get(id);
        if (known == null || !known.ends().equals(ends) || known.at() != found) {
            List<Cell> way = wayOf.getOrDefault(id, List.of());
            Set<Cell> needs = new HashSet<>();
            for (Cell end : ends) {
                if (way.contains(end)) continue; // that is known to hold
                for (Cell at : end.equals(box) ? beside(box) : List.of(end)) {
                    List<Cell> out = crew.waysOut.from(at, Map.of());
                    if (out == null) continue;
                    needs.addAll(standsOn(out));
                    break;
                }
            }
            known = new Beyond(ends, found, needs);
            beyond.put(id, known);
        }
        return known.needs();
    }

    /** Where a body stands that takes the box. */
    private List<Cell> beside(Cell box) {
        List<Cell> out = new ArrayList<>();
        for (int down = 0; down <= 1; down++) for (int[] d : SIDES) {
            Cell at = box.offset(d[0], -down, d[1]);
            if (crew.reach().world().standable(at)) out.add(at);
        }
        return out;
    }

    /** The scaffolds these cells stand on and go through, with all that holds those up. */
    private Set<Cell> standsOn(List<Cell> way) {
        Set<Cell> on = new HashSet<>();
        for (Cell c : way) for (Cell s : List.of(c, c.offset(0, -1, 0))) {
            if (hangs.containsKey(s)) holdUp(s, on);
            else if (crew.board.scaffolds().containsKey(s)) on.add(s); // a block put down for a step
        }
        return on;
    }

    /** The ways out of all who have one, and by {@link #needed} what each of them stands on. */
    private List<List<Cell>> out() {
        List<List<Cell>> all = new ArrayList<>();
        needed.clear();
        wayOf.clear();
        for (var b : crew.members().values()) {
            List<Cell> out = crew.waysOut.from(b.pose().cell(), Map.of());
            if (out == null) continue; // it is in the air or shut in; what it stands on is busy (Crew.scaffoldBusy)
            all.add(out);
            if (!crew.wide()) continue;
            Set<Cell> on = standsOn(out);
            needed.put(b.id(), on);
            wayOf.put(b.id(), out);
            if (on.isEmpty()) crew.trails.forget(b.id()); // from the ground it goes up another way
        }
        return all;
    }

    private final Map<String, Set<Cell>> needed = new HashMap<>();

    /** More may come down yet, once those above have climbed down. */
    boolean changing() {
        return same < SAME;
    }

    private boolean holds(Collection<Cell> left) {
        return ways != null && work.containsAll(left)
            && ways.entrySet().stream().allMatch(e -> e.getValue().equals(crew.board.world().state(e.getKey())));
    }

    private void find(Collection<Cell> left) {
        work = Set.copyOf(left);
        ways = null;
        Set<Cell> all = new HashSet<>();
        List<Cell> from = null;
        for (List<Cell> out : crew.wide() ? outs : out()) {
            if (!crew.wide()) all.addAll(out); // there they are looked at anew more often than the rest
            from = out;
        }
        if (from == null) return;
        if (crew.wide()) crew.siteWalks.soon();
        else crew.siteWalks.renew();
        Set<Cell> to = new HashSet<>(work);
        Set<String> lacks = lacks();
        for (var c : crew.ledger().containers()) {
            if (!BuildBoard.box(crew.board.template()).near(c.cell(), Supplies.HERE)) continue;
            if (!crew.wide() || !c.known() || lacks.stream().anyMatch(c.contents()::containsKey)) to.add(c.cell());
        }
        if (crew.wide()) {
            // what nobody gets to yet keeps the scaffolds round it, and the others come down meanwhile
            Map<Cell, List<Cell>> boxes = new HashMap<>();
            for (Cell c : to) boxes.computeIfAbsent(box(c, 0, 0, 0), k -> new ArrayList<>()).add(c);
            Set<Cell> there = crew.siteWalks.routes(from.getLast(), s -> nearOne(boxes, s));
            if (there == null) return;
            all.addAll(there);
        } else for (Cell c : to) {
            Set<Cell> there = crew.siteWalks.routes(from.getLast(), s -> CleanupTasks.near(s, c));
            if (there == null || there.isEmpty() && work.contains(c)) return; // nobody gets there yet: it may take any of them
            all.addAll(there);
        }
        Map<Cell, String> found = new HashMap<>();
        for (Cell c : all) {
            found.put(c, crew.board.world().state(c));
            Cell under = c.offset(0, -1, 0);
            found.put(under, crew.board.world().state(under));
        }
        ways = found;
    }

    /**
     * What the last blocks take and nobody has on him. On a wide site only the boxes with that in them are somewhere to go: the ways to all 230 of
     * the tower's held half of its last 5,000 scaffolds, and for hours nothing came down (live, January 1).
     */
    private Set<String> lacks() {
        Map<String, Integer> takes = new HashMap<>();
        for (Cell c : work) {
            String drawn = crew.board.template().cells().get(c); // null: something to take out beside the drawing
            if (drawn != null) Materials.uses(drawn, crew.board.facts()).forEach(item -> takes.merge(item, 1, Integer::sum));
        }
        for (var b : crew.members().values()) b.inventory().counts().forEach((item, n) -> takes.computeIfPresent(item, (k, left) -> left - n));
        takes.values().removeIf(n -> n <= 0);
        return takes.keySet();
    }

    static Cell box(Cell c, int dx, int dy, int dz) {
        int side = CleanupTasks.CLEAR;
        return new Cell(Math.floorDiv(c.x(), side) + dx, Math.floorDiv(c.y(), side) + dy, Math.floorDiv(c.z(), side) + dz);
    }

    static boolean nearOne(Map<Cell, List<Cell>> boxes, Cell s) {
        for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
            for (Cell c : boxes.getOrDefault(box(s, x, y, z), List.of())) if (CleanupTasks.near(s, c)) return true;
        }
        return false;
    }
}
