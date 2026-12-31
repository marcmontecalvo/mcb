package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.body.CutRule;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/** Standing spots for a {@link Goal.Reach}, and the arrival test. */
public final class Spots {
    /** The head of the ranking re-sorted sound-first for a place (four off-centre eyes each). */
    public static final int SOUND_RANKED = 8;
    /** Eye offset a sound spot must still work from: the motor stops within 0.2 of the centre. */
    public static final double SOUND_OFFSET = 0.15;

    private final ReachWorld world;
    private final double reach;
    private final ReachCheck check;
    private final SpotSearch search;
    /** Walk floods by (from, maxDrop): a batch asks about the same body many times in one decision. */
    private final Map<FloodKey, WalkFlood> floods = new HashMap<>();

    public Spots(ReachWorld world) {
        this(world, ReachCheck.REACH);
    }

    /** A different reach (creative 5.0, a test's short arm); the body's own is {@link ReachCheck#REACH}. */
    public Spots(ReachWorld world, double reach) {
        this.world = world;
        this.reach = reach;
        this.check = new ReachCheck(world, reach);
        this.search = new SpotSearch(world, new ReachCheck(world, reach, true)); // it asks only whether there is a point
    }

    /** Ranked spots, best first; empty when no known cell works. */
    public List<Spot> find(SpotRequest request) {
        List<Cell> stands = search.stands(request);
        if (stands.isEmpty()) return List.of();
        WalkFlood flood = flood(request.from(), request.maxDrop());
        var ranked = new ArrayList<Stands.Ranked>(stands.size());
        for (Cell stand : stands) {
            ranked.add(new Stands.Ranked(stand, flood.cost(stand), stand.distanceSquared(request.from()),
                Stands.cleanFeet(world, stand), request.claimed().contains(stand), covers(request, stand)));
        }
        ranked.sort(Stands.ORDER);
        boolean place = request.goal().purpose() == Goal.Purpose.PLACE;
        var spots = new ArrayList<Spot>(ranked.size());
        for (Stands.Ranked r : ranked) {
            boolean sound = place && Stands.sound(check, r.stand(), request.goal(), request.supports());
            spots.add(new Spot(r.stand(), r.walk(), sound, r.covers(), r.claimed()));
        }
        if (place) soundFirst(spots);
        return List.copyOf(spots);
    }

    /**
     * Why {@link #find} came back empty, for a log line: how many candidate cells around the target
     * each refusal (a {@link Verdict} reason, {@code unstandable}, {@code occupied}, {@code avoided},
     * {@code crowded}) took out. {@code nothing_to_break} on every cell means the target is already
     * gone: the goal is done, not unreachable.
     */
    public Map<String, Integer> refusals(SpotRequest request) {
        return search.refusals(request);
    }

    /**
     * Every stand of a reach goal, with the targets each serves, never a cell in {@code occupied}.
     *
     * @param cuts what a walk may dig: also offers the stands it could dig out (see {@link StandSearch}); null for none
     */
    public SortedMap<Cell, Stand> stands(Goal goal, Set<Cell> occupied, CutRule cuts) {
        return stands(goal, occupied, cuts, null);
    }

    /**
     * Every stand of a reach goal, also offering ungrounded pillar stands when {@code placeable} is non-null and
     * no grounded or carved off-target stand exists.
     */
    public SortedMap<Cell, Stand> stands(Goal goal, Set<Cell> occupied, CutRule cuts, Predicate<Cell> placeable) {
        return new StandSearch(world, reach, occupied, cuts, placeable).run(goal);
    }

    /** {@link #refusals(SpotRequest)} of all the goal's targets together. */
    public Map<String, Integer> refusals(Goal goal, Set<Cell> occupied) {
        Map<String, Integer> why = new TreeMap<>();
        for (Goal.Reach one : parts(goal)) {
            refusals(SpotRequest.of(one, one.target()).occupied(occupied)).forEach((reason, n) -> why.merge(reason, n, Integer::sum));
        }
        return why;
    }

    /** The goal's targets the body can work from where it is now. */
    public SortedSet<Cell> served(Pose body, Goal goal) {
        SortedSet<Cell> out = new TreeSet<>();
        for (Goal.Reach one : parts(goal)) if (near(body, one.target()) && arrived(body, one, Set.of()).ok()) out.add(one.target());
        return out;
    }

    /** Asked every tick for every target of a walk: the far ones cost a distance, not a ray. No shape reaches a block and a half from its cell's centre. */
    private boolean near(Pose body, Cell target) {
        Vec eye = ReachCheck.eye(body);
        double dx = target.x() + 0.5 - eye.x(), dy = target.y() + 0.5 - eye.y(), dz = target.z() + 0.5 - eye.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz) <= reach + 1.5;
    }

    /** One goal per target. */
    static List<Goal.Reach> parts(Goal goal) {
        if (goal instanceof Goal.Reach r) return List.of(r);
        if (goal instanceof Goal.ReachAny any) return any.targets().stream().map(any::reach).toList();
        throw new IllegalArgumentException("not a reach goal: " + goal);
    }

    /** Can the body do the goal from where it is now: real eye, not crowding a place target, not standing in an avoided cell, nor falling far when what it stands on is broken. */
    public Verdict arrived(Pose body, Goal.Reach goal, Set<Cell> supports) {
        if (goal.avoid().contains(body.cell())) return Verdict.no("avoided");
        if (ReachCheck.fillsCell(goal) && ReachCheck.crowded(body, goal.target())) return Verdict.no("crowded");
        if (goal.purpose() == Goal.Purpose.BREAK && Footing.needs(world, body, goal.target())) return Verdict.no("long_drop");
        return check.check(ReachCheck.eye(body), goal, supports);
    }

    /** The stands that work for a goal, unranked (a batch scores them its own way). */
    List<Cell> stands(SpotRequest request) {
        return search.stands(request);
    }

    /**
     * The walks from a body's cell that {@link #find} ranks by, shared between asks of one decision: the
     * route to a spot is {@code flood(request.from(), request.maxDrop()).route(spot.stand())}.
     */
    public WalkFlood flood(Cell from, int maxDrop) {
        return floods.computeIfAbsent(new FloodKey(from, maxDrop), k -> WalkFlood.from(world, from, maxDrop, WalkFlood.LIMIT));
    }

    /**
     * Within the head of the list a stand that still places from an eye off its centre goes before
     * one that places only from the exact centre (run 20261120T083111010944Z); the sort is stable.
     */
    private static void soundFirst(List<Spot> spots) {
        int head = Math.min(SOUND_RANKED, spots.size());
        var sorted = new ArrayList<>(spots.subList(0, head));
        sorted.sort((a, b) -> Boolean.compare(!a.sound(), !b.sound()));
        for (int i = 0; i < head; i++) spots.set(i, sorted.get(i));
    }

    /**
     * How many of the cover cells (the cells to be placed soon) a body standing here also places.
     * A cell the body would stand in is not one.
     */
    private int covers(SpotRequest request, Cell stand) {
        if (request.cover().isEmpty()) return 0;
        Vec eye = ReachCheck.eyeAt(stand);
        Cell head = stand.offset(0, 1, 0);
        int n = 0;
        for (var cover : request.cover().entrySet()) {
            Cell cell = cover.getKey();
            if (cell.equals(stand) || cell.equals(head)) continue;
            if (check.placeFrom(eye, cell, cover.getValue(), request.supports()).ok()) n++;
        }
        return n;
    }

    private record FloodKey(Cell from, int maxDrop) {}
}
