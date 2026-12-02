package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * How one body that is shut in gets out, in order (a door never shuts a body in: walks go through it): a fall it
 * survives, a scaffold column ({@link ScaffoldMoves#climbOut}), whatever else its own planner finds, and last the
 * job's own blocks ({@link BreakOut}). A column is raised ahead of the work in there, so that nothing closes over
 * where it goes; the others leave the place behind and wait until nothing is left to do in it. What it says to do is
 * a {@link Step}; the worker does it.
 */
final class ShutIn {
    /** What an escape walk is for: to see whether there is a way, to a cell to break from, or out through the gap. */
    enum Leg { LOOK, STAND, EXIT }

    sealed interface Step permits Edit, Move, Wait, Again {}

    record Edit(BuildTask task) implements Step {}

    record Move(Goal goal, WalkRules rules, Leg leg, String what) implements Step {}

    record Wait(String why) implements Step {}

    /** Something changed: decide again. */
    record Again() implements Step {}

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};

    private enum Look { FALL, WALK }

    private final Crew crew;
    private final Body body;
    private final String id;
    /** The walks out looked for, by the ground and the load they were looked for with: each once. */
    private final Set<List<Object>> looked = new HashSet<>();
    /** The host was told that nothing gets this body out. */
    private boolean told;
    /** The cell it last walked to in order to break from there. */
    private Cell stood;

    ShutIn(Crew crew, Body body) {
        this.crew = crew;
        this.body = body;
        this.id = body.id();
    }

    /** The body can walk away: what it tried while it could not is forgotten. */
    void free() {
        looked.clear();
        told = false;
    }

    /** A fall the body survives leads out and has not been tried as things are: it builds no column meanwhile. */
    boolean falls() {
        Cell feet = body.pose().cell();
        Egress egress = new Egress(crew);
        Set<Cell> pocket = pocket(egress, feet);
        return pocket != null && !looked.contains(tried(Look.FALL, pocket)) && fall(egress, feet) != null;
    }

    /**
     * The walk out by a fall the body survives that is deeper than the standing spots take. Null when no fall leads
     * out, or this has been tried as things are.
     */
    private Move drop(Egress egress, Cell feet, Set<Cell> pocket, long tick) {
        if (!looked.add(tried(Look.FALL, pocket))) return null;
        List<Cell> way = fall(egress, feet);
        return way == null ? null : new Move(Goal.standOn(way.getLast()), crew.walkRules(tick), Leg.LOOK, "drop down and out");
    }

    private List<Cell> fall(Egress egress, Cell feet) {
        return crew.reach().dropOut(feet, Map.of(), egress.past(feet), body.vitals().health());
    }

    /**
     * A walk out that the standing spots do not know of, left to the body's own planner (a ladder, water, a cut through
     * ground nobody owns, its spare blocks to stand on). Null when there is nowhere to send it, or this has been tried
     * as things are.
     */
    private Move look(Egress egress, Cell feet, Set<Cell> pocket, long tick) {
        if (!looked.add(tried(Look.WALK, pocket))) return null;
        Set<Cell> exits = egress.exits(feet, pocket);
        return exits.isEmpty() ? null : new Move(Goal.standOn(exits), crew.walkRules(tick), Leg.LOOK, "look for a way out");
    }

    /** The cells the body is shut in with, unless it is on its way up its own column or they are too many to look at. */
    private Set<Cell> pocket(Egress egress, Cell feet) {
        ScaffoldPlans.Plan own = crew.scaffolding.of(id);
        return own != null && own.out() ? null : egress.pocket(feet);
    }

    /** What marks one way out as tried: with the ground as it is and what the body carries. */
    private List<Object> tried(Look how, Set<Cell> pocket) {
        return List.of(how, ground(pocket), body.inventory().counts());
    }

    /** The states of the cells that make the pocket what it is. */
    private Map<Cell, String> ground(Set<Cell> pocket) {
        Map<Cell, String> out = new TreeMap<>();
        for (Cell p : pocket) {
            for (int[] d : FACES) {
                Cell n = p.offset(d[0], d[1], d[2]);
                out.put(n, String.valueOf(crew.board.world().state(n)));
            }
        }
        return out;
    }

    /** The next thing to do on the way out of the body's own break-out. */
    Step carryOut(BreakOuts.Hold hold, long tick) {
        Cell feet = body.pose().cell();
        for (Cell c : hold.blocks) {
            Verdict now = crew.board.verdict(c);
            if (now == Verdict.PLACE) continue; // it is out
            if (!BreakOut.breakable(crew, body, c, tick)) {
                if (crew.members().values().stream().anyMatch(m -> m.pose().cell().offset(0, -1, 0).equals(c))) {
                    return new Wait("waiting_for_body");
                }
                return giveUp(tick);
            }
            BuildTask breaking = Openings.breaking(c);
            if (crew.reach().check(body.pose(), breaking) == null) return new Edit(breaking);
            Set<Cell> taken = crew.taken(id, tick);
            Optional<Cell> stand = stand(hold, breaking, taken);
            if (stand.isPresent() && !(stand.get().equals(feet) && feet.equals(stood))) {
                stood = stand.get();
                return new Move(Goal.standOn(stood), crew.walkRules(tick), Leg.STAND, "walk " + stood.text() + " to break out");
            }
            if (stand.isEmpty() && !taken.isEmpty() && stand(hold, breaking, Set.of()).isPresent()) {
                return new Wait("waiting_for_body");
            }
            return giveUp(tick);
        }
        return leave(hold, Leg.EXIT, tick);
    }

    /** A cell behind the blocks to break one from, one it is not in already first. */
    private Optional<Cell> stand(BreakOuts.Hold hold, BuildTask breaking, Set<Cell> taken) {
        Cell feet = body.pose().cell();
        return crew.reach().spots(feet, List.of(breaking), taken).spots().stream()
            .filter(s -> hold.inside.contains(s.stand()))
            .min(Comparator.comparing((WorkReach.Spot s) -> s.stand().equals(feet)).thenComparingDouble(WorkReach.Spot::walk)
                .thenComparing(WorkReach.Spot::stand))
            .map(WorkReach.Spot::stand);
    }

    private Move leave(BreakOuts.Hold hold, Leg leg, long tick) {
        return new Move(Goal.standOn(hold.exit), crew.walkRules(tick), leg, "walk " + hold.exit.text() + " out");
    }

    private Step giveUp(long tick) {
        stood = null;
        crew.breakOuts.abandon(id, tick);
        return new Again();
    }

    /** An escape walk failed: the walk through the job's own blocks, or to them, is given up. */
    void failed(Leg leg, long tick) {
        if (leg != Leg.LOOK) giveUp(tick);
    }

    /**
     * There is nothing to walk to or to do where the body is ({@code move} is what it would do instead): behind
     * another's break-out it follows it out; shut in with work it cannot get to ({@code wanted}), it leaves, by a
     * fall, by what its planner finds or by a break-out of its own. Null: {@code move} stands.
     */
    Step stuck(boolean wanted, Scout.Move move, long tick) {
        Cell feet = body.pose().cell();
        BreakOuts.Hold other = crew.breakOuts.around(feet);
        if (other != null) {
            boolean open = other.blocks.stream().noneMatch(c -> crew.board.verdict(c) == Verdict.OK);
            // a walk that only follows: when it fails, the one whose break-out it is carries on
            return open && looked.add(List.of(other)) ? leave(other, Leg.LOOK, tick) : new Wait("waiting_for_break_out");
        }
        if (!wanted) return null;
        Egress egress = new Egress(crew);
        Set<Cell> pocket = pocket(egress, feet);
        if (pocket == null) return null;
        if ((move instanceof Scout.Load || move instanceof Scout.Survey) && chestInside(feet)) return null;
        Move out = drop(egress, feet, pocket, tick);
        if (out == null) out = look(egress, feet, pocket, tick);
        if (out != null) return out;
        BreakOut.Found found = BreakOut.find(crew, egress, body, pocket, tick);
        if (found != null) {
            stood = null;
            crew.breakOuts.start(body, pocket, found);
            return new Again();
        }
        if (!told) {
            told = true;
            crew.ctx.hub().emit(crew.jobId, "job_shut_in", Map.of("body", id, "cell", feet.text(),
                "why", "no walk, fall or scaffolding leads out, and no block of the job's own may be broken for it"));
        }
        return new Wait("shut_in");
    }

    /** A chest of the crew is in reach of some stand it can walk to. */
    private boolean chestInside(Cell feet) {
        List<BuildTask> chests = new ArrayList<>();
        for (Cell box : crew.ledger().containerCells()) {
            chests.add(new BuildTask(BuildTask.Kind.USE, box, null, null, Map.of(), null, false, 0, false, false, false, false));
        }
        return !chests.isEmpty() && !crew.reach().spots(feet, chests, Set.of()).spots().isEmpty();
    }
}
