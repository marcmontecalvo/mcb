package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.scaffold.ScaffoldGame;
import com.vulpine.mcb.core.build.scaffold.Towers;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * The scaffolding the job has decided to put up for cells nobody can stand to reach: a tower or a
 * bridge, one plan per body, its cells claimed by that body and placed bottom up (a tower) or tower side
 * out (a bridge). A plan is not a second way of working: its next cell is an ordinary SCAFFOLD task in
 * the pool, so the body walks to a spot that reaches it, places it and decides again. When every cell
 * stands, the walk to the cell the plan was for finds the new top by itself.
 */
final class ScaffoldPlans {
    static final String ITEM = ItemIds.SCAFFOLDING;

    enum Kind {
        /** A stand: a tower or a bridge. */
        REACH,
        /** The column a shut-in body leaves by ({@link Egress}); its target is the cell on top. */
        OUT,
        /** A stand to take a scaffold down from that no other stand reaches; it is kept until that one is gone. */
        DOWN,
        /** A face to click ({@link PropWork}); it comes down as soon as the target is in. */
        PROP,
        /** Power for a moment beside a finished machine ({@link PulseWork}). */
        PULSE,
        /** A stand to clear an overhead site cell that no ground stand reaches; it is kept until that cell is gone. */
        CLEAR,
        /** A stand to pick up what lies out of reach and the build is short of; it is kept until that is gone. */
        PICK,
        /** The way up to another floor ({@link Lifts}); its target is the cell one steps off to. It is kept until the clean-up. */
        LIFT,
        /** The way from the ground to floors that have none ({@link Entrance}); its target is the cell one steps off to. It is kept as long as it is needed. */
        ENTRANCE;

        /** A wrong block of the house is worked on from the one stand till the right one is in. */
        static Kind standFor(Crew crew, BuildTask target) {
            if (target.kind() != BuildTask.Kind.BREAK) return REACH;
            if (crew.board.scaffolds().containsKey(target.cell())) return DOWN;
            return crew.phase() == Phase.SITE ? CLEAR : REACH;
        }
    }

    /** @param filling the target is a container that stands already: the stand is for its items (REACH) */
    record Plan(String owner, Cell target, List<Cell> cells, Kind kind, String item, boolean filling) {
        Plan {
            cells = List.copyOf(cells);
        }

        Plan(String owner, Cell target, List<Cell> cells, Kind kind, String item) {
            this(owner, target, cells, kind, item, false);
        }

        static Plan reach(String owner, Cell target, List<Cell> cells) {
            return new Plan(owner, target, cells, Kind.REACH, ITEM);
        }

        static Plan reach(String owner, BuildTask target, List<Cell> cells) {
            return new Plan(owner, target.cell(), cells, Kind.REACH, ITEM, target.kind() == BuildTask.Kind.FILL);
        }

        static Plan down(String owner, Cell target, List<Cell> cells) {
            return new Plan(owner, target, cells, Kind.DOWN, ITEM);
        }

        static Plan out(String owner, List<Cell> column) {
            return new Plan(owner, column.getLast().offset(0, 1, 0), column, Kind.OUT, ITEM);
        }

        static Plan lift(String owner, Cell exit, List<Cell> column) {
            return new Plan(owner, exit, column, Kind.LIFT, ITEM);
        }

        static Plan entrance(String owner, Cell exit, List<Cell> column) {
            return new Plan(owner, exit, column, Kind.ENTRANCE, ITEM);
        }

        boolean out() {
            return kind == Kind.OUT;
        }

        /** A way up for all: nothing is worked on from it. */
        private boolean way() {
            return kind == Kind.LIFT || kind == Kind.ENTRANCE;
        }

        /** A stand of plain blocks: its owner goes up on it itself, nobody puts it up from beside it ({@link Pillars}). */
        boolean solid() {
            return !item.equals(ITEM) && (kind == Kind.REACH || kind == Kind.DOWN || kind == Kind.CLEAR);
        }

        /** Where a body on top of it stands. */
        Cell top() {
            return cells.getLast().offset(0, 1, 0);
        }

        private boolean done(Crew crew) {
            return switch (kind) {
                case OUT, PULSE -> false;
                case LIFT -> crew.phase() == Phase.CLEANUP || crew.abandoned();
                case ENTRANCE -> crew.entrance.over();
                case PICK -> !crew.fallen.liesIn(target);
                case DOWN -> !crew.board.scaffolds().containsKey(target);
                case CLEAR -> {
                    if (crew.phase() != Phase.SITE) yield true;
                    String s = crew.board.world().state(target);
                    if (s == null) yield false;
                    String name = States.parse(s).name();
                    yield States.AIR.contains(name) || States.FLUIDS.contains(name);
                }
                case REACH, PROP -> filling ? crew.board.done(target) : crew.board.verdict(target) == Verdict.OK;
            };
        }

        private boolean stands(String state) {
            return state != null && States.parse(state).name().equals(item);
        }
    }

    /** Maximum distinct tower shapes retried after a dropped tower collapses before giving up on the target. */
    static final int MAX_TOWER_RETRIES = 2;
    private final Map<String, Plan> byOwner = new LinkedHashMap<>();
    /** A block this close to a target decides what reaches it. */
    private static final int NEAR = 4;
    /**
     * Targets a finished tower or bridge did not make reachable: not planned for again (Python's {@code towered})
     * until something near them is built or taken away.
     */
    private final Set<Cell> towered = new HashSet<>();
    /** Distinct tower/bridge cell lists already built to completion for each target (not repeated on retry). */
    private final Map<Cell, Set<List<Cell>>> tried = new HashMap<>();
    /** By target, the plans nobody got to a cell of, all found on the board of {@link #unstartedOn}. */
    private final Map<Cell, Set<List<Cell>>> unstarted = new HashMap<>();
    private long unstartedOn;
    /** Most recent completed tower/bridge cells per target, checked for collapse on {@link #retry}. */
    private final Map<Cell, List<Cell>> lastTower = new HashMap<>();
    /** Targets and the bodies that could put nothing up for them: not asked again until the world or the stock changes. */
    private final Map<Cell, Set<String>> settled = new HashMap<>();
    /** What nobody had enough of for that: item -> how many more. */
    private final Map<String, Integer> lacking = new TreeMap<>();
    private List<Object> settledAt = List.of();
    /** The columns shut-in bodies left by, and come back by to take them down. */
    private final Set<Cell> ways = new HashSet<>();
    /** The temporary blocks that stand for a face, until their target is in and they are gone. */
    private final List<Plan> props = new ArrayList<>();
    /** The stands to take scaffolds down from, until those are gone. */
    private final List<Plan> standing = new ArrayList<>();
    /** Idle towers on their way down for the scaffolding a new one lacks. */
    private final Reclaim reclaim = new Reclaim();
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

    /** Somebody is putting up a way to another floor. */
    boolean lifting() {
        return byOwner.values().stream().anyMatch(p -> p.kind() == Kind.LIFT);
    }

    /** Idle towers are coming down: until their scaffolding is back, no new one is planned. */
    boolean reclaiming() {
        return reclaim.live();
    }

    /** Some plan is live, or towers are coming down for one. */
    boolean any() {
        return !byOwner.isEmpty() || reclaim.live();
    }

    /** Some plan is live that has to do with one of these cells. */
    boolean any(Predicate<Cell> cells) {
        return byOwner.values().stream().anyMatch(p -> cells.test(p.target()) || p.cells().stream().anyMatch(cells));
    }

    /** Some plan is live that the build itself waits for. */
    boolean building() {
        return building(c -> true);
    }

    /** As {@link #building()}, of the plans for these targets (and the columns out: those go before everything). */
    boolean building(Predicate<Cell> targets) {
        return reclaim.live() || byOwner.values().stream().anyMatch(p -> p.out() || p.kind() != Kind.DOWN && p.kind() != Kind.LIFT && targets.test(p.target()));
    }

    /**
     * The scaffolds that do not come down yet: what stands of the live plans, the stands whose cell is not in yet and
     * those scaffolds are taken down from, with all that they hang on. A stand for a cell no stance reaches, or for
     * one of a house the job gave up, is of no use any more.
     */
    Set<Cell> held(Crew crew, long tick) {
        // a job that gave the house up places from none of its stands again: those come down
        standing.removeIf(p -> p.done(crew) || !p.way() && crew.deferrals.stanceless(p.target(), tick)
            || p.kind() == Kind.REACH && crew.abandoned());
        Set<Cell> out = new HashSet<>();
        ArrayDeque<Cell> todo = new ArrayDeque<>();
        for (Plan p : byOwner.values()) if (!p.out()) todo.addAll(p.cells());
        for (Plan p : standing) todo.addAll(p.cells());
        while (!todo.isEmpty()) {
            Cell c = todo.poll();
            if (!crew.board.scaffolds().containsKey(c) || !out.add(c)) continue;
            for (int[] d : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}}) todo.add(c.offset(d[0], d[1], d[2]));
        }
        for (Plan p : byOwner.values()) if (p.kind() == Kind.DOWN) out.remove(p.target());
        for (Plan p : standing) if (p.kind() == Kind.DOWN) out.remove(p.target()); // a REACH target is the house's
        return out;
    }

    private Plan theEntrance() {
        return java.util.stream.Stream.concat(byOwner.values().stream(), standing.stream()).filter(p -> p.kind() == Kind.ENTRANCE).findFirst().orElse(null);
    }

    /** A way up from the ground is being put up, or stands. */
    boolean entering() {
        return theEntrance() != null;
    }

    /** Where one steps off it; null when there is none. */
    Cell entrance() {
        Plan p = theEntrance();
        return p == null ? null : p.target();
    }

    boolean ofEntrance(Cell c) {
        Plan p = theEntrance();
        return p != null && p.cells().contains(c);
    }

    /** Idle towers come down for the {@code n} blocks a tower from {@code base} for {@code target} lacks; false when they do not make that up. */
    boolean reclaim(Crew crew, Cell base, Cell target, int n, long tick) {
        boolean before = reclaim.live();
        if (!reclaim.begin(crew, base, target, n, tick)) return false;
        if (!before) version++;
        return true;
    }

    /** {@code self} can put up nothing that serves this target, as things are (another may hold the scaffolding for it). */
    void settle(Cell target, String self) {
        if (settled.computeIfAbsent(target, k -> new HashSet<>()).add(self)) version++;
    }

    /** Something could be put up with {@code n} more of the item than any body can get hold of. */
    void lacks(String item, int n) {
        if (n > 0) lacking.merge(item, n, Math::max);
    }

    /** What the job is short of to put up what the cells it has set aside need: item -> how many more. */
    Map<String, Integer> lacking() {
        return new TreeMap<>(lacking);
    }

    private long columnsTried;

    /** A way on to a floor by one more column is searched for: that is what a look for a tower costs. */
    void columnTried() {
        columnsTried++;
    }

    long columnsTried() {
        return columnsTried;
    }

    /** The looks for a tower so far, and at which of them each target had its last. */
    private long looks;
    private final Map<Cell, Long> lookedAt = new HashMap<>();

    /** Somebody looks for a tower for the target now. */
    void look(Cell target) {
        lookedAt.put(target, ++looks);
    }

    /** Decisions in a row that a body only looks for towers in. */
    private static final int ROUNDS = 5;
    private final Map<String, Integer> rounds = new HashMap<>();

    /** The body looks at some more targets on its next decision; false when it has done so often enough for now. */
    boolean lookOn(String self) {
        if (rounds.merge(self, 1, Integer::sum) < ROUNDS) return true;
        rounds.remove(self);
        return false;
    }

    /** Smaller for the one whose last look is longer ago; 0 for one that had none. */
    long lookedAt(Cell target) {
        return lookedAt.getOrDefault(target, 0L);
    }

    /** {@code now}: what the answers rest on; when it is not what they rested on, they are forgotten. */
    void settledAt(List<Object> now) {
        if (now.equals(settledAt)) return;
        settledAt = now;
        settled.clear();
        lacking.clear();
    }

    /** Changes further off than this, in blocks along any axis, do not make a tower possible that was not. */
    private static final int AROUND_IT = 8;
    /** So long the answers of the late clean-up hold where nothing changes, in ticks. */
    private static final int HOLDS = 12_000;
    private long settledVersion = -1, forgotten;
    private Map<String, Integer> lackedOf = Map.of();

    /**
     * As {@link #settledAt}, for the late clean-up of a wide site, where every piece that comes down was a reason to ask for a tower to each of the 150
     * others again: ten bots stood and thought for nine tenths of the time (live tower, January 1). Only what changed near a target makes that another question.
     */
    void settledNear(BuildBoard board, Map<String, Integer> stock, long tick) {
        Set<Cell> moved = new HashSet<>();
        boolean more = !lacking.isEmpty() && lacking.keySet().stream().anyMatch(i -> stock.getOrDefault(i, 0) > lackedOf.getOrDefault(i, 0));
        lackedOf = stock;
        if (more || settledVersion < 0 || tick - forgotten >= HOLDS || !board.changedSince(settledVersion, moved::add)) {
            settled.clear();
            lacking.clear();
            forgotten = tick;
        } else if (!moved.isEmpty()) {
            settled.keySet().removeIf(t -> moved.stream().anyMatch(c -> Math.abs(c.x() - t.x()) <= AROUND_IT && Math.abs(c.y() - t.y()) <= AROUND_IT && Math.abs(c.z() - t.z()) <= AROUND_IT));
        }
        settledVersion = board.version();
    }

    /** How many bodies found that they can put nothing up for it. */
    int settledBy(Cell target) {
        return settled.getOrDefault(target, Set.of()).size();
    }

    /** A tower for this target was finished, or none by {@code self} is possible as things are: it makes no plan for it. */
    boolean settled(Cell target, String self) {
        return towered.contains(target) || settled.getOrDefault(target, Set.of()).contains(self);
    }

    /** The target is another question now than when it was settled. */
    void unsettle(Cell target) {
        towered.remove(target);
        tried.remove(target);
        lastTower.remove(target);
        settled.remove(target);
    }

    /** Some of the bodies may still put something up for the target. */
    boolean pending(Cell target, Set<String> bodies) {
        return !towered.contains(target) && !settled.getOrDefault(target, Set.of()).containsAll(bodies);
    }

    /** The tower or bridge for this target stands. */
    void finished(Cell target) {
        towered.add(target);
    }

    /** Records a completed tower or bridge and remembers its cells so a retry picks an alternative if it falls. */
    void finished(Cell target, List<Cell> cells) {
        finished(target);
        List<Cell> copy = List.copyOf(cells);
        tried.computeIfAbsent(target, k -> new HashSet<>()).add(copy);
        lastTower.put(target, copy);
    }

    /** Nobody gets to a cell of the plan: it is not made for its target again until something near that changes. */
    void failed(Plan p) {
        tried.computeIfAbsent(p.target(), k -> new HashSet<>()).add(List.copyOf(p.cells()));
        version++;
    }

    /**
     * No stand reaches a cell of the plan with the board at {@code version}: while no block changes it is not made again.
     * The cell itself is only set aside for a time, and a crew that has forty such towers to choose from would go round
     * them for ever.
     */
    void unstarted(Plan p, long version) {
        if (version != unstartedOn) unstarted.clear();
        unstartedOn = version;
        unstarted.computeIfAbsent(p.target(), k -> new HashSet<>()).add(List.copyOf(p.cells()));
    }

    boolean unstarted(Cell target, List<Cell> cells, long version) {
        return version == unstartedOn && unstarted.getOrDefault(target, Set.of()).contains(cells);
    }

    /** The walk up a solid stand ended: it stands for its target, or it is not to be tried again. */
    void climbed(Plan p, boolean up) {
        if (up) {
            finished(p.target(), p.cells());
            standing.add(p);
        } else {
            failed(p);
        }
        drop(p.owner());
    }

    /** As many stands as are tried for one target were tried for this one and did not serve it. */
    boolean triedOften(Cell target) {
        return tried.getOrDefault(target, Set.of()).size() >= MAX_TOWER_RETRIES;
    }

    /** True when this exact cell sequence was already built and finished for {@code target}, or could not be. */
    boolean tried(Cell target, List<Cell> cells) {
        return tried.getOrDefault(target, Set.of()).contains(cells);
    }

    /**
     * Nobody can do anything and nobody reaches these: another tower may go up for those whose last finished one did not help,
     * up to {@link #MAX_TOWER_RETRIES} distinct shapes. It fell since, or it stands where no walk leads on to it any more (a
     * scaffold it was climbed from has been taken back): that one comes down with the rest.
     */
    boolean retry(Set<Cell> targets) {
        boolean any = false;
        for (Cell t : targets) {
            if (!towered.contains(t) || lastTower.get(t) == null || tried.getOrDefault(t, Set.of()).size() >= MAX_TOWER_RETRIES) continue;
            standing.removeIf(p -> p.target().equals(t));
            towered.remove(t);
            settled.remove(t);
            any = true;
        }
        if (any) version++;
        return any;
    }

    /**
     * A block changed: what a tower could not reach near it, another may. A broken or replaced target
     * itself, or a broken cell of a still-standing stand, is unsettled even when scaffolding is what changed;
     * unrelated neighbor scaffolding itself still changes nothing.
     */
    void changed(Cell c, String was, String now) {
        towered.remove(c);
        tried.remove(c);
        lastTower.remove(c);
        if (now == null || !States.isScaffolding(now)) {
            if (byOwner.values().stream().noneMatch(p -> p.out() && p.cells().contains(c))) ways.remove(c);
        }
        boolean dropped = standing.removeIf(p -> {
            if (!p.cells().contains(c) || p.stands(now)) return false;
            if (p.solid()) return true; // dug out by the body that is done up there: that is no new question
            towered.remove(p.target());
            tried.remove(p.target());
            lastTower.remove(p.target());
            return true;
        });
        if (dropped) version++;
        if (States.isScaffolding(was) || States.isScaffolding(now)) return;
        towered.removeIf(t -> {
            if (Math.abs(t.x() - c.x()) > NEAR || Math.abs(t.y() - c.y()) > NEAR || Math.abs(t.z() - c.z()) > NEAR) {
                return false;
            }
            tried.remove(t);
            lastTower.remove(t);
            return true;
        });
    }

    void add(Plan p) {
        Plan before = byOwner.put(p.owner(), p);
        // its target went in a tick after its face, and the body is at the next already: the block still has to come out
        if (before != null && before.kind() == Kind.PROP) props.add(before);
        if (p.out()) ways.addAll(p.cells());
        version++;
    }

    /** Somebody is to put something up in the cell. */
    boolean holds(Cell cell) {
        return byOwner.values().stream().anyMatch(p -> p.cells().contains(cell));
    }

    void drop(String owner) {
        if (byOwner.remove(owner) != null) version++;
    }

    /** Drops every live house-building plan ({@link Kind#REACH}, {@link Kind#PROP}) and held build stand when the job gives up. */
    void abandon(ClaimTable claims) {
        List<Plan> dropped = new ArrayList<>();
        byOwner.values().removeIf(p -> {
            if (p.kind() != Kind.REACH && p.kind() != Kind.PROP && p.kind() != Kind.PULSE && p.kind() != Kind.PICK) return false;
            dropped.add(p);
            return true;
        });
        for (Plan p : dropped) {
            for (Cell c : p.cells()) claims.release(ClaimKey.cell(c), p.owner());
        }
        boolean changed = !dropped.isEmpty();
        changed |= standing.removeIf(p -> p.kind() == Kind.REACH);
        changed |= !towered.isEmpty();
        towered.clear();
        tried.clear();
        lastTower.clear();
        if (changed) version++;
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

    /** Blocks still to place for {@code p}. */
    int missing(Plan p, Crew crew) {
        int n = 0;
        for (Cell c : p.cells()) if (!p.stands(crew.board.world().state(c))) n++;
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
            boolean givenUp = crew.abandoned() && (p.kind() == Kind.REACH || p.kind() == Kind.PROP || p.kind() == Kind.PULSE || p.kind() == Kind.PICK);
            if (!crew.members().containsKey(p.owner()) || p.done(crew) || givenUp) {
                if (p.kind() == Kind.PROP && !givenUp) props.add(p);
                drop(p.owner());
                continue;
            }
            if (p.solid()) continue; // its owner's walk puts it up
            Cell next = null;
            boolean blocked = false;
            for (Cell c : p.cells()) {
                String s = crew.board.world().state(c);
                if (p.stands(s)) continue;
                if (s == null || !States.REPLACEABLE.contains(States.parse(s).name()) || setAside(crew, p, c, tick) || !held(crew, p, c)) {
                    blocked = true;
                }
                next = c;
                break;
            }
            if (next == null) {
                if (p.way()) {
                    crew.siteWalks.soon(); // whoever put it up goes up it at once
                } else {
                    finished(p.target(), p.cells());
                    crew.deferrals.release(p.target());
                }
                drop(p.owner());
                if (p.kind() == Kind.PROP) props.add(p);
                if (p.kind() == Kind.PICK) crew.fallen.served(p.target());
                if (p.kind() == Kind.DOWN || p.kind() == Kind.REACH || p.kind() == Kind.CLEAR || p.kind() == Kind.PICK || p.way()) standing.add(p);
                continue;
            }
            if (blocked) {
                drop(p.owner());
                if (p.kind() == Kind.PROP) failed(p); // the same again would go the same way
                if (!p.way()) crew.deferrals.noStance(p.target(), tick);
                continue;
            }
            out.add(task(crew, p, next));
        }
        out.addAll(takenBack(crew));
        boolean live = reclaim.live();
        out.addAll(reclaim.tasks(crew, live ? crew.heldScaffolds(tick) : Set.of(), tick));
        if (live && !reclaim.live()) version++;
        return out;
    }

    /**
     * The scaffolding would stay where it is put. A tower planned on top of what a walk had put up to climb by has nothing under
     * it once that is taken down again: the plan is for a world that is gone.
     */
    private static boolean held(Crew crew, Plan p, Cell c) {
        if (!p.item().equals(ITEM)) return true;
        return Towers.scaffoldDistance(c, Openings.over(crew.board.world(), Map.of(c, ITEM)), crew.board.facts()) < ScaffoldGame.UNSTABLE;
    }

    /** A temporary block goes where no stand reaches the template's block: that is why it is put there. */
    private static boolean setAside(Crew crew, Plan p, Cell c, long tick) {
        return crew.deferrals.deferred(c, tick) && !(p.kind() == Kind.PROP && crew.deferrals.stanceless(c, tick));
    }

    /** The temporary blocks whose targets are in: the lowest of each comes out and the rest falls with it. */
    private List<BuildTask> takenBack(Crew crew) {
        List<BuildTask> out = new ArrayList<>();
        // the world has a block a tick before the board does
        props.removeIf(p -> p.cells().stream().noneMatch(c -> crew.board.scaffolds().containsKey(c) || p.stands(crew.board.world().state(c))));
        for (Plan p : props) {
            if (crew.board.verdict(p.target()) != Verdict.OK) {
                // the target goes in against the block above it, seen from below: a scaffold of an earlier try there is in the way
                Cell under = p.target().offset(0, -1, 0);
                if (p.cells().getFirst().equals(p.target().offset(0, 1, 0)) && crew.board.scaffolds().containsKey(under)) out.add(Openings.breaking(under));
                continue;
            }
            p.cells().stream().filter(crew.board.scaffolds()::containsKey).findFirst().ifPresent(c ->
                out.add(new BuildTask(BuildTask.Kind.BREAK, c, null, null, Map.of(), null, false, 0, false, false, false, false)));
        }
        return out;
    }

    static BuildTask task(Crew crew, Plan p, Cell next) {
        return new BuildTask(BuildTask.Kind.SCAFFOLD, next, p.item(), p.item(), Map.of(p.item(), 1),
            Zones.zoneOf(crew.board.template(), p.target()), false, 0, false, false, false, false);
    }
}
