package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The scaffolding the job has decided to put up for cells nobody can stand to reach: a tower or a
 * bridge, one plan per body, its cells claimed by that body and placed bottom up (a tower) or tower side
 * out (a bridge). A plan is not a second way of working: its next cell is an ordinary SCAFFOLD task in
 * the pool, so the body walks to a spot that reaches it, places it and decides again. When every cell
 * stands, the walk to the cell the plan was for finds the new top by itself.
 */
final class ScaffoldPlans {
    static final String ITEM = ItemIds.SCAFFOLDING;

    /**
     * {@code bridge}: cells hang off standing scaffolding instead of rising from the ground; {@code out}:
     * the column a shut-in body leaves by ({@link Egress}), its target the cell on top.
     */
    record Plan(String owner, Cell target, List<Cell> cells, boolean bridge, boolean out) {
        Plan {
            cells = List.copyOf(cells);
        }
    }

    private final Map<String, Plan> byOwner = new LinkedHashMap<>();
    /** A block this close to a target decides what reaches it. */
    private static final int NEAR = 4;
    /**
     * Targets a finished tower or bridge did not make reachable: not planned for again (Python's {@code towered})
     * until something near them is built or taken away.
     */
    private final Set<Cell> towered = new HashSet<>();
    /** Targets and the bodies that could put nothing up for them: not asked again until the world or the stock changes. */
    private final Map<Cell, Set<String>> settled = new HashMap<>();
    private List<Object> settledAt = List.of();
    /** The columns shut-in bodies left by, and come back by to take them down. */
    private final Set<Cell> ways = new HashSet<>();
    private long version;

    Plan of(String owner) {
        return byOwner.get(owner);
    }

    /** Who planned the scaffold that goes into this cell, or null when it is not part of a plan. */
    String ownerOf(Cell c) {
        for (Plan p : byOwner.values()) if (p.cells().contains(c)) return p.owner();
        return null;
    }

    /** This cell is a plan's target, or within reach of one (its scaffold will serve this cell too). */
    boolean served(Cell c) {
        for (Plan p : byOwner.values()) {
            Cell t = p.target();
            if (Math.abs(t.x() - c.x()) <= 3 && Math.abs(t.z() - c.z()) <= 3 && Math.abs(t.y() - c.y()) <= 3) return true;
        }
        return false;
    }

    /** Taking this down shuts in whoever does it from inside. */
    boolean way(Cell c) {
        return ways.contains(c);
    }

    /** Some plan is live. */
    boolean any() {
        return !byOwner.isEmpty();
    }

    /** {@code self} can put up nothing that serves this target, as things are (another may hold the scaffolding for it). */
    void settle(Cell target, String self) {
        settled.computeIfAbsent(target, k -> new HashSet<>()).add(self);
    }

    /** {@code now}: what the answers rest on; when it is not what they rested on, they are forgotten. */
    void settledAt(List<Object> now) {
        if (now.equals(settledAt)) return;
        settledAt = now;
        settled.clear();
    }

    /** A tower for this target was finished, or none by {@code self} is possible as things are: it makes no plan for it. */
    boolean settled(Cell target, String self) {
        return towered.contains(target) || settled.getOrDefault(target, Set.of()).contains(self);
    }

    /** Some of the bodies may still put something up for the target. */
    boolean pending(Cell target, Set<String> bodies) {
        return !towered.contains(target) && !settled.getOrDefault(target, Set.of()).containsAll(bodies);
    }

    /** The tower or bridge for this target stands. */
    void finished(Cell target) {
        towered.add(target);
    }

    /** A block changed: what a tower could not reach near it, another may. Scaffolding itself is no such change. */
    void changed(Cell c, String was, String now) {
        if (States.isScaffolding(was) || States.isScaffolding(now)) return;
        towered.removeIf(t -> Math.abs(t.x() - c.x()) <= NEAR && Math.abs(t.y() - c.y()) <= NEAR && Math.abs(t.z() - c.z()) <= NEAR);
    }

    void add(Plan p) {
        byOwner.put(p.owner(), p);
        if (p.out()) ways.addAll(p.cells());
        version++;
    }

    void drop(String owner) {
        if (byOwner.remove(owner) != null) version++;
    }

    /** Bumps whenever a plan comes or goes, so the cached pool knows it is stale. */
    long version() {
        return version;
    }

    /** A cell of some plan could not be placed: the plan is given up (what stands is cleaned up with the rest). */
    Plan failedAt(Cell c) {
        for (Plan p : List.copyOf(byOwner.values())) {
            if (p.cells().contains(c)) {
                drop(p.owner());
                return p;
            }
        }
        return null;
    }

    /** Scaffolding blocks still to place for {@code p}. */
    int missing(Plan p, Crew crew) {
        int n = 0;
        for (Cell c : p.cells()) if (!States.isScaffolding(crew.board.world().state(c))) n++;
        return n;
    }

    /**
     * The next cell of every live plan as a task. A plan ends here when its target is done, its owner
     * left, a cell is held by something else or set aside, or every cell stands (the target is then
     * remembered: one tower per target, as in Python).
     */
    List<BuildTask> tasks(Crew crew, long tick) {
        List<BuildTask> out = new ArrayList<>();
        for (Plan p : List.copyOf(byOwner.values())) {
            if (!crew.members().containsKey(p.owner()) || !p.out() && crew.board.verdict(p.target()) == Verdict.OK) {
                drop(p.owner());
                continue;
            }
            Cell next = null;
            boolean blocked = false;
            for (Cell c : p.cells()) {
                String s = crew.board.world().state(c);
                if (States.isScaffolding(s)) continue;
                if (s == null || !States.REPLACEABLE.contains(States.parse(s).name()) || crew.deferrals.deferred(c, tick)) {
                    blocked = true;
                }
                next = c;
                break;
            }
            if (next == null) {
                finished(p.target());
                crew.deferrals.release(p.target());
                drop(p.owner());
                continue;
            }
            if (blocked) {
                drop(p.owner());
                crew.deferrals.noStance(p.target(), tick);
                continue;
            }
            out.add(task(crew, p.target(), next));
        }
        return out;
    }

    static BuildTask task(Crew crew, Cell target, Cell next) {
        return new BuildTask(BuildTask.Kind.SCAFFOLD, next, ITEM, ITEM, Map.of(ITEM, 1), Zones.zoneOf(crew.board.template(), target),
            false, 0, false, false, false, false);
    }
}
