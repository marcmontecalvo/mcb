package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.item.TerrainBlocks;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * The way to a cell that can only be done from a place the build has closed: a post that hangs from a ceiling over a
 * sealed space, a log of a shaft with walls all round, the water of a tank in a closed attic. No stand, no scaffolding and no single block taken out reaches it.
 * A player digs in through a few of his own blocks, does it and puts them back. So does a body: its planner may break
 * plain blocks of the build close to the cell, at a price, and what it broke goes back in by the ordinary rules. It comes
 * out again as any body does that is shut in ({@link ShutIn}, {@link BreakOut}). Only on a wide site: a small one is built
 * in an order that closes nothing in, and what is out of reach there is so for want of scaffolding, which the job says.
 */
final class DigIns {
    /** How far from the cell its own blocks may come out. */
    private static final int ROUND = 6;
    /** What taking one out and putting it back is worth, in ticks of walking. */
    private static final double PRICE = 60;
    /** So often a cell is dug in for as things are. */
    private static final int TRIES = 2;
    /** So far from the cell, and one further down, a hole is looked for to do it from. */
    private static final int HOLE = 2;
    static final Set<String> CLIMBED = Set.of("minecraft:scaffolding", "minecraft:ladder", "minecraft:vine");
    /** Digging for two cells this near to each other goes one after the other. */
    private static final int APART = 2 * ROUND;
    /** From no further off than this a body outside the site digs in as well: it stands beside the last scaffold, down in a shaft, with nothing else to come for. */
    private static final int BESIDE = 16;

    private record Dig(Cell target, Set<Cell> stands) {}

    private final Crew crew;
    private final Map<String, Dig> byBody = new HashMap<>();
    private final Map<Cell, Integer> tried = new HashMap<>();

    DigIns(Crew crew) {
        this.crew = crew;
    }

    /** The walk in for {@code t}; null when it was tried, somebody digs close by, or there is nowhere in there to do it from. */
    Scout.Dig make(String self, Cell feet, BuildTask t, long tick) {
        Cell target = t.cell();
        if (crew.phase() == Phase.SITE) {
            if (!crew.wide() || t.kind() != BuildTask.Kind.BREAK || tried.getOrDefault(target, 0) >= TRIES || others(self, target, ROUND)) return null;
            tried.merge(target, 1, Integer::sum);
            return go(self, target, beside(t), tick);
        }
        // from far out there the way in is not found: it comes for something else first
        if (!Egress.room(crew).contains(feet) && feet.distanceSquared(target) > BESIDE * BESIDE) return null;
        boolean left = t.kind() == BuildTask.Kind.BREAK && crew.board.scaffolds().containsKey(target); // a piece of a way out, down in the ground
        if (!crew.wide() || t.kind() != BuildTask.Kind.PLACE && !t.bucket() && !left || tried.getOrDefault(target, 0) >= TRIES) return null;
        if (others(self, target, APART)) return null;
        Set<Cell> stands = stands(t);
        stands.retainAll(open(target, stands));
        // in an open shaft there is nothing to stand on, and no walk ends on the rim of a hopper
        if (t.kind() == BuildTask.Kind.PLACE && stands.stream().noneMatch(c -> footing(c) && !onRim(c))) {
            Set<Cell> inside = within(t);
            inside.addAll(hollowed(t));
            inside.retainAll(open(target, inside));
            if (!inside.isEmpty()) stands = inside;
        }
        tried.merge(target, 1, Integer::sum);
        return go(self, target, stands.isEmpty() ? beside(t) : stands, tick);
    }

    /** Somebody has dug in for the cell, as things are. */
    boolean tried(Cell target) {
        return tried.containsKey(target);
    }

    /** A teammate digs for a cell this near. */
    private boolean others(String self, Cell target, int apart) {
        byBody.keySet().retainAll(crew.members().keySet());
        return byBody.entrySet().stream().anyMatch(e -> !e.getKey().equals(self) && near(e.getValue().target(), target, apart));
    }

    private Scout.Dig go(String self, Cell target, Set<Cell> stands, long tick) {
        if (stands.isEmpty()) return null;
        byBody.put(self, new Dig(target, stands));
        WayIn.Found in = crew.phase() == Phase.SITE ? null : WayIn.find(crew, crew.members().get(self), stands, c -> near(c, target, ROUND) && !c.equals(target), tick);
        if (in != null) crew.breakOuts.startIn(crew.members().get(self), in);
        crew.dugInFor(target);
        crew.ctx.hub().emit(crew.jobId, "job_dig_in", Map.of("body", self, "for", target.text(), "stands", stands.size()));
        return new Scout.Dig(target, Goal.standOn(stands), rules(target, tick));
    }

    /**
     * Where a body has a cell deep in the ground before its feet or its eyes, such as the foot of a shaft one block wide or the end of a crawl
     * space: the way there goes through the ground beside it, which is nobody's and is filled again in the clean-up ({@link Restores}).
     */
    private Set<Cell> beside(BuildTask t) {
        Cell target = t.cell();
        Set<Cell> out = new TreeSet<>();
        for (int down = 0; down <= 1; down++) {
            Cell level = target.offset(0, -down, 0);
            if (t.kind() == BuildTask.Kind.BREAK) out.add(level); // through it
            for (int[] d : Openings.FACES) if (d[1] == 0) out.add(level.offset(d[0], 0, d[2]));
        }
        out.removeIf(c -> !ground(c) || !ground(c.offset(0, 1, 0)));
        return out;
    }

    /** Open, still to be dug, or ground that is nobody's. */
    private boolean ground(Cell c) {
        if (crew.board.template().cells().get(c) != null) return open(c) || crew.phase() == Phase.SITE && crew.board.verdict(c) != Verdict.OK;
        return open(c) || crew.board.template().cells().asIs(c) && !crew.board.scaffolds().containsKey(c);
    }

    /** The body is where it was to dig to: the cell it came for; null otherwise. */
    Cell arrived(String id, Cell feet) {
        Dig d = byBody.get(id);
        if (d == null || !d.stands().contains(feet)) return null;
        inside.put(id, d.target());
        return d.target();
    }

    /** Who dug in, and for which cell. */
    private final Map<String, Cell> inside = new HashMap<>();

    /** The body dug in to somewhere and has not been out since. */
    boolean inside(String id) {
        return inside.containsKey(id);
    }

    /** What it dug in for and is not in yet; null when that is done. */
    Cell wanted(String id) {
        Cell c = inside.get(id);
        return c == null || crew.board.verdict(c) == Verdict.OK ? null : c;
    }

    void out(String id) {
        inside.remove(id);
    }

    /** The walk is over, or the cell is done. */
    void over(String id) {
        byBody.remove(id);
    }

    /** A block that is no scaffolding changed: what did not help near it may now. */
    void changed(Cell c) {
        if (tried.isEmpty() || !byBody.isEmpty() || crew.breakOuts.opened(c)) return; // what is dug out and put back is no such change
        tried.keySet().removeIf(t -> near(t, c, 2));
    }

    /** Open cells the task can be done from, whoever gets there and however. */
    private Set<Cell> stands(BuildTask t) {
        Set<Cell> out = new TreeSet<>();
        Cell c = t.cell();
        for (Cell feet : new Box(c.offset(-5, -6, -5), c.offset(5, 4, 5))) {
            if (open(feet) && open(feet.offset(0, 1, 0)) && !feet.equals(c) && !feet.offset(0, 1, 0).equals(c)
                && crew.reach().check(feet, t) == null) out.add(feet);
        }
        return out;
    }

    /**
     * Where a block lies between others on all sides, inside a floor or a wall three thick: in the place of the two beside it, which are dug out on the
     * way in. The last block of the tower's walls were such ones, and no opening of a block or two showed them (live, December 31).
     */
    private Set<Cell> within(BuildTask t) {
        Cell target = t.cell();
        Set<Cell> out = new TreeSet<>();
        for (int down = 0; down <= 1; down++) {
            for (int[] d : Openings.FACES) {
                if (d[1] != 0) continue;
                Cell feet = target.offset(d[0], -down, d[2]);
                if (passable(feet) && passable(feet.offset(0, 1, 0)) && !open(feet.offset(0, -1, 0)) && does(feet, t, feet, feet.offset(0, 1, 0))) out.add(feet);
            }
        }
        return out;
    }

    /**
     * Where a body does the task from once the one or two blocks in the place of its feet and its head are out: a hole in the floor of a room one block
     * high, from which it looks up at the pistons over that (live base, January 1).
     */
    private Set<Cell> hollowed(BuildTask t) {
        Cell target = t.cell();
        Set<Cell> out = new TreeSet<>();
        for (Cell feet : new Box(target.offset(-HOLE, -HOLE - 1, -HOLE), target.offset(HOLE, 1, HOLE))) {
            Cell head = feet.offset(0, 1, 0);
            if (feet.equals(target) || head.equals(target) || !passable(head)) continue;
            if (low(feet)) { // on half a block it takes up the cell over its head as well
                Cell over = feet.offset(0, 2, 0);
                if (!over.equals(target) && passable(over) && does(feet, t, head, over)) out.add(feet);
            } else if (passable(feet) && (open(feet.offset(0, -1, 0)) ? gap(feet, t, head) : does(feet, t, feet, head))) {
                out.add(feet);
            }
        }
        return out;
    }

    /** With these two out a body there does the task, and nothing falls that stands on them: under a rail is no place to dig. */
    private boolean does(Cell feet, BuildTask t, Cell one, Cell other) {
        return BreakOut.holdsNothing(crew, Stream.of(one, other).filter(c -> !open(c)).toList(), c -> false) && crew.reach().with(Map.of(one, BlockState.AIR, other, BlockState.AIR)).check(feet, t) == null;
    }

    private boolean onRim(Cell feet) {
        String under = crew.board.world().state(feet.offset(0, -1, 0));
        return under != null && under.startsWith("minecraft:hopper");
    }

    /** Under the feet is a gap no deeper than one block: with a spare one in it a body there does the task. */
    private boolean gap(Cell feet, BuildTask t, Cell head) {
        Cell under = feet.offset(0, -1, 0);
        if (under.equals(t.cell()) || open(under.offset(0, -1, 0))) return false;
        return crew.reach().with(Map.of(feet, BlockState.AIR, head, BlockState.AIR, under, "minecraft:cobblestone")).check(feet, t) == null;
    }

    /** The lower half of a block is in the cell, and a body stands on that. */
    boolean low(Cell feet) {
        String s = crew.board.world().state(feet);
        return s != null && s.contains("_slab[") && s.contains("type=bottom");
    }

    /**
     * The stands that a way leads to from outside the blocks it may take out. The trunk of a tree whose leaves nobody
     * can put back has none, and the walk looked for one for a minute and a half, 300 blocks away.
     */
    private Set<Cell> open(Cell target, Set<Cell> stands) {
        Set<Cell> out = new HashSet<>(), seen = new HashSet<>();
        for (Cell stand : stands) {
            if (!seen.add(stand)) continue;
            Set<Cell> part = new HashSet<>(Set.of(stand));
            Deque<Cell> next = new ArrayDeque<>(part);
            boolean outside = false;
            while (!next.isEmpty()) {
                Cell c = next.poll();
                for (int[] d : Openings.FACES) {
                    Cell n = c.offset(d[0], d[1], d[2]);
                    if (!near(n, target, ROUND)) outside = true;
                    else if (!part.contains(n) && passable(n)) {
                        part.add(n);
                        next.add(n);
                    }
                }
            }
            seen.addAll(part);
            if (outside) out.addAll(part);
        }
        return out;
    }

    /** Nothing in the way, or something that may come out. */
    private boolean passable(Cell c) {
        if (open(c) || climbed(c)) return true;
        if (crew.board.template().cells().get(c) == null) return natural(c);
        return crew.board.verdict(c) != Verdict.OK || crew.openings.removable(c);
    }

    /** Ground that is nobody's: the walk digs through it, and it is filled in again ({@link Restores}). */
    private boolean natural(Cell c) {
        String s = crew.board.world().state(c);
        return s != null && !crew.board.scaffolds().containsKey(c) && !crew.ownedByOther(c) && TerrainBlocks.BREAKABLE.contains(States.parse(s).name());
    }

    /** A body stays there: on a block, in water, or on something it climbs. */
    private boolean footing(Cell feet) {
        return !open(feet.offset(0, -1, 0)) || climbed(feet);
    }

    /** A body is in there as in the open: what it wants to do from the middle of its own scaffolding it does once that is out ({@link Worker}). */
    boolean climbed(Cell c) {
        String in = crew.board.world().state(c);
        return in != null && CLIMBED.contains(States.parse(in).name());
    }

    private boolean open(Cell c) {
        String s = crew.board.world().state(c);
        return s != null && !States.isSolid(s, crew.board.facts()) && !States.FLUIDS.contains(States.parse(s).name());
    }

    /** What a body may take out and put up round {@code target} on its way there, or out from there. */
    WalkRules rules(Cell target, long tick) {
        WalkRules rules = crew.walkRules(tick);
        Set<Cell> free = new HashSet<>();
        Map<Cell, Double> priced = new HashMap<>();
        for (Cell c : new Box(target.offset(-ROUND, -ROUND, -ROUND), target.offset(ROUND, ROUND, ROUND))) {
            if (c.equals(target) || crew.board.template().cells().get(c) == null) continue;
            boolean stands = crew.board.verdict(c) == Verdict.OK;
            if (BlockState.isAir(crew.board.template().cells().get(c))) { // a closed gap: a block to stand on may go in there, and comes out before it is closed again
                free.add(c);
                continue;
            }
            if (stands && !crew.openings.removable(c)) continue;
            free.add(c); // where something is still to come a spare block may stand for now
            if (stands) priced.put(c, PRICE);
            // one that is done from in there as well, such as the piston beside it, would be the last to close, over the head of who came in by it
            else if (crew.phase() != Phase.SITE && crew.deferrals.wasStanceless(c)) priced.put(c, 3 * PRICE);
        }
        return rules.withProtected(rules.fixed().but(free, Set.of())).withCostly(priced).withNoFallDamage();
    }

    private static boolean near(Cell a, Cell b, int within) {
        return Math.abs(a.x() - b.x()) <= within && Math.abs(a.y() - b.y()) <= within && Math.abs(a.z() - b.z()) <= within;
    }
}
