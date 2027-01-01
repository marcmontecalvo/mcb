package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * How one body that is shut in gets out, in order (a door never shuts a body in: walks go through it): a fall it
 * survives, a scaffold column ({@link ScaffoldMoves#climbOut}), whatever else its own planner finds, and last the
 * job's own blocks ({@link BreakOut}). A column is raised ahead of the work in there, so that nothing closes over
 * where it goes; the others leave the place behind and wait until nothing is left to do in it. What it says to do is
 * a {@link Step}; the worker does it.
 */
final class ShutIn {
    /**
     * What an escape walk is for: to see whether there is a way (the planner's, behind another's break-out, or only
     * out of its way), down a fall, to a cell to break from, or out through the gap.
     */
    enum Leg { LOOK, DROP, STAND, EXIT }

    sealed interface Step permits Edit, Move, Wait, Again {}

    record Edit(BuildTask task) implements Step {}

    record Move(Goal goal, WalkRules rules, Leg leg, String what) implements Step {}

    record Wait(String why) implements Step {}

    /** Something changed: decide again. */
    record Again() implements Step {}

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};

    private enum Look { FALL, WALK, SPEND, DIG, LID, FILL, HOLE }

    /** Ticks until the lid of the hole is looked at again. */
    private static final int LID_AGAIN = 200;

    private final Crew crew;
    private final Body body;
    private final String id;
    /** The walks out looked for, by the ground and the load they were looked for with: each once. */
    private final Set<List<Object>> looked = new HashSet<>();
    /** Of those, the falls whose walk failed: they are no way out, so a block may be broken in spite of them. */
    private final Set<List<Object>> fellShort = new HashSet<>();
    /** The fall or the planner's walk out it set out on last, as {@link #looked} knows it; null on any other walk. */
    private List<Object> trying;
    /** Of the walks out looked for, those that failed; and of these, the ones {@link #retry} has brought back. */
    private final Set<List<Object>> failed = new HashSet<>(), retried = new HashSet<>();
    /** The host was told that nothing gets this body out. */
    private boolean told;
    /** The cell it last walked to in order to break from there. */
    private Cell stood;

    ShutIn(Crew crew, Body body) {
        this.crew = crew;
        this.body = body;
        this.id = body.id();
    }

    /** A way in of its own begins. */
    void begin() {
        stood = null;
    }

    /** The body can walk away: what it tried while it could not is forgotten. */
    void free() {
        looked.clear();
        fellShort.clear();
        failed.clear();
        retried.clear();
        told = false;
    }

    /**
     * Nothing else is left to happen: the walks out that failed are tried again, as {@link BreakOuts#retry} does with
     * the ways through the job's blocks. Each comes back once on the ground as it is, and once more whenever the ground
     * has {@code changed} since, the ground outside the pocket too; false when there is none to bring back.
     */
    boolean retry(boolean changed) {
        if (changed) retried.clear();
        failed.removeAll(retried);
        if (failed.isEmpty()) return false;
        looked.removeAll(failed);
        fellShort.removeAll(failed);
        retried.addAll(failed);
        failed.clear();
        return true;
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
        List<Object> how = tried(Look.FALL, pocket);
        if (!looked.add(how)) return null;
        List<Cell> way = fall(egress, feet);
        if (way == null) return null;
        trying = how;
        return new Move(Goal.standOn(way.getLast()), crew.walkRules(tick), Leg.DROP, "drop down and out");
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
        List<Object> how = tried(Look.WALK, pocket);
        if (!looked.add(how)) return null;
        Set<Cell> exits = egress.exits(feet, pocket);
        if (exits.isEmpty()) return null;
        trying = how;
        return new Move(Goal.standOn(exits), crew.walkRules(tick), Leg.LOOK, "look for a way out");
    }

    /**
     * The bottom of the hole the body dug itself in by: the cell of the build in the pocket it stands in from where the most blocks are out straight
     * above. Null for one that did not dig in, or has no such hole.
     */
    Cell itsHole(Cell feet) {
        if (!crew.digIns.inside(id)) return null;
        Set<Cell> pocket = pocket(new Egress(crew), feet);
        Cell best = null;
        int most = 1;
        for (Cell c : pocket == null ? Set.<Cell>of() : new TreeSet<>(pocket)) {
            if (!inItsHole(c)) continue;
            int high = 1;
            while (high < HIGHEST && BlockState.isAir(String.valueOf(crew.board.world().state(c.offset(0, high, 0))))) high++;
            if (high > most + 1) { // two are what it needs to stand in
                most = high;
                best = c;
            }
        }
        return best;
    }

    private static final int HIGHEST = 8;

    /** Done inside, it goes to the hole it came by, and up that ({@link #fillUp}): closed behind it from in there nothing would let it out. */
    private Move toItsHole(Cell feet, Set<Cell> pocket, long tick) {
        Cell hole = itsHole(feet);
        if (hole == null || hole.equals(feet) || hole.x() == feet.x() && hole.z() == feet.z()) return null;
        List<Object> how = tried(Look.HOLE, pocket);
        if (!looked.add(how)) return null;
        trying = how;
        return new Move(Goal.standOn(hole), crew.digIns.rules(feet, tick), Leg.LOOK, "back to the hole it came by");
    }

    /** It stands where a block of the build belongs: what is over it in that column closes only once it is out. */
    boolean inItsHole(Cell feet) {
        return crew.wide() && crew.phase() != Phase.SITE && crew.board.verdict(feet) == Verdict.PLACE && States.isStructure(crew.board.template().cells().get(feet));
    }

    /**
     * At the bottom of a hole of its own in a wall the body puts the wall's block under its feet, as a player does, and so again until it is out: the hole
     * is filled as it goes. Climbing out on scaffolds left them in there, and what was deeper than an arm's length was never filled (live base, January 1).
     */
    private Move fillUp(Cell feet, Set<Cell> pocket, long tick) {
        if (!inItsHole(feet) || crew.held(feet)) return null;
        String drawn = crew.board.template().cells().get(feet);
        if (!crew.board.facts().of(States.parse(drawn).name()).fullCube()) return null;
        for (int up = 1; up <= 2; up++) if (!BlockState.isAir(String.valueOf(crew.board.world().state(feet.offset(0, up, 0))))) return null;
        Map<String, Integer> cost = Materials.cost(drawn, crew.board.facts());
        String item = cost.size() == 1 ? cost.keySet().iterator().next() : null;
        if (item == null || body.inventory().count(item) == 0 || crew.claims().heldByOther(ClaimKey.cell(feet), id, tick)) return null;
        List<Object> how = tried(Look.FILL, pocket);
        if (!looked.add(how)) return null;
        trying = how;
        Map<String, Integer> kept = new HashMap<>(body.inventory().counts());
        kept.remove(item);
        var rules = crew.walkRules(tick);
        return new Move(Goal.standOn(feet.offset(0, 1, 0)), rules.withReserved(kept)
            .withProtected(FixedCells.copyOf(rules.protectedCells()).but(Set.of(feet), Set.of())), Leg.LOOK, "fill the hole under its feet");
    }

    /**
     * The last way on a wide site: as {@link #look}, and what the build still needs may be stood on too, and its blocks round the body may come out as
     * for a {@link DigIns dig in}: who dug in to the middle of a wall is at the bottom of a hole too low to build himself up in, and nine others waited
     * for him (live tower, January 1). What is left standing where nothing belongs is taken out again as any other such block, and drops what it was.
     */
    private Move spend(Egress egress, Cell feet, Set<Cell> pocket, long tick) {
        List<Object> how = tried(Look.SPEND, pocket);
        if (!crew.wide() || !looked.add(how)) return null;
        Set<Cell> exits = egress.exits(feet, pocket);
        if (exits.isEmpty()) return null;
        trying = how;
        var rules = crew.digIns.rules(feet, tick).withReserved(Map.of());
        return new Move(Goal.standOn(exits), rules.withProtected(FixedCells.copyOf(rules.protectedCells()).but(shaft(pocket), Set.of())), Leg.LOOK, "step out on what it carries");
    }

    /**
     * The open cells over the pocket that a block of the drawing goes into: it climbs up in there on what it puts under its feet, and that comes out
     * again for the block. A bot stood at the bottom of a shaft the drawing fills with basalt, with 125 dirt on it (giant base, December 31).
     */
    private Set<Cell> shaft(Set<Cell> pocket) {
        Set<Cell> out = new HashSet<>();
        for (Cell p : pocket) {
            for (Cell c = p; crew.board.index(c) >= 0 && BlockState.isAir(String.valueOf(crew.board.world().state(c))); c = c.offset(0, 1, 0)) out.add(c);
        }
        return out;
    }

    /** The cells the body is shut in with ({@link Egress#trap}), unless it is on its way up its own column and has what is still to go into it. */
    private Set<Cell> pocket(Egress egress, Cell feet) {
        ScaffoldPlans.Plan own = crew.scaffolding.of(id);
        return own != null && own.out() && (body.inventory().count(own.item()) > 0 || own.cells().stream().allMatch(crew.board.scaffolds()::containsKey))
            ? null : egress.trap(feet);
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
        trying = null;
        if (hold.in != null) return carryIn(hold, tick);
        Cell feet = body.pose().cell();
        for (Cell c : hold.blocks) {
            Verdict now = crew.board.verdict(c);
            if (now == Verdict.PLACE) continue; // it is out
            if (!BreakOut.breakable(crew, body, c, tick)) {
                // another stands on it, or has it in hand (one behind these blocks breaks it for this body)
                if (crew.claims().heldByOther(ClaimKey.cell(c), id, tick)
                    || crew.members().values().stream().anyMatch(m -> m.pose().cell().offset(0, -1, 0).equals(c))) {
                    return new Wait("waiting_for_body");
                }
                return giveUp(tick);
            }
            BuildTask breaking = Openings.breaking(c);
            if (crew.reach().check(body.pose(), breaking) == null) return new Edit(breaking);
            Set<Cell> taken = crew.taken(id, tick);
            Optional<Cell> stand = stand(hold, breaking, feet, taken);
            if (stand.isPresent() && !(stand.get().equals(feet) && feet.equals(stood))) {
                stood = stand.get();
                return new Move(Goal.standOn(stood), crew.walkRules(tick), Leg.STAND, "walk " + stood.text() + " to break out");
            }
            if (stand.isEmpty() && !taken.isEmpty() && stand(hold, breaking, feet, Set.of()).isPresent()) {
                return new Wait("waiting_for_body");
            }
            return giveUp(tick);
        }
        return leave(hold, Leg.EXIT, tick);
    }

    /** The next thing to do on the body's own way in: the next block from the last cell of the way it is got at from, then the walk to its end. */
    private Step carryIn(BreakOuts.Hold hold, long tick) {
        Cell feet = body.pose().cell();
        for (Cell c : hold.blocks) {
            if (crew.board.verdict(c) == Verdict.PLACE) continue; // it is out
            if (!WayIn.comesOut(crew, body, c, tick)) return noWayIn(c, "stays", tick);
            BuildTask breaking = Openings.breaking(c);
            if (crew.reach().check(body.pose(), breaking) == null) return new Edit(breaking);
            Cell from = null;
            for (Cell at : hold.in) {
                if (!crew.reach().world().standable(at)) break;
                if (crew.reach().check(at, breaking) == null) from = at;
            }
            if (from == null || from.equals(feet) || from.equals(stood)) return noWayIn(c, String.valueOf(crew.reach().check(body.pose(), breaking)), tick);
            stood = from;
            return new Move(Goal.standOn(from), crew.walkRules(tick), Leg.STAND, "walk " + from.text() + " to open a way in");
        }
        return new Move(Goal.standOn(hold.exit), crew.walkRules(tick), Leg.EXIT, "walk " + hold.exit.text() + " in");
    }

    private Step noWayIn(Cell block, String why, long tick) {
        crew.ctx.hub().emit(crew.jobId, "job_no_way_in", Map.of("body", id, "block", block.text(), "feet", body.pose().cell().text(), "why", why));
        return giveUp(tick);
    }

    /** A cell behind the blocks for a body in {@code from} to break one from, one it is not in already first. */
    private Optional<Cell> stand(BreakOuts.Hold hold, BuildTask breaking, Cell from, Set<Cell> taken) {
        return crew.reach().spots(from, List.of(breaking), taken).spots().stream()
            .filter(s -> hold.inside.contains(s.stand()))
            .min(Comparator.comparing((WorkReach.Spot s) -> s.stand().equals(from)).thenComparingDouble(WorkReach.Spot::walk)
                .thenComparing(WorkReach.Spot::stand))
            .map(WorkReach.Spot::stand);
    }

    /**
     * Behind another's break-out whose next block is still in, and it is this body that keeps the other from it (it
     * stands on the only spot the other could break it from, or on the block): this one breaks it from where it is,
     * or else gets out of the way. Null when the other is not kept from it by this body.
     */
    private Step help(BreakOuts.Hold hold, long tick) {
        Body breaker = crew.members().get(hold.breaker);
        Optional<Cell> next = hold.blocks.stream().filter(c -> crew.board.verdict(c) == Verdict.OK).findFirst();
        if (breaker == null || next.isEmpty()) return null;
        BuildTask breaking = Openings.breaking(next.get());
        Cell feet = body.pose().cell();
        boolean on = feet.offset(0, -1, 0).equals(next.get());
        Cell from = breaker.pose().cell();
        Cell wanted = null; // the spot this body keeps the other from
        if (!on) {
            Set<Cell> taken = crew.taken(hold.breaker, tick);
            if (crew.reach().check(breaker.pose(), breaking) == null || stand(hold, breaking, from, taken).isPresent()) return null;
            taken.remove(feet);
            taken.remove(feet.offset(0, 1, 0));
            wanted = stand(hold, breaking, from, taken).orElse(null);
            if (wanted == null) return null;
        }
        if (crew.reach().check(body.pose(), breaking) == null && BreakOut.breakable(crew, body, next.get(), tick)) {
            return new Edit(breaking);
        }
        return makeRoom(hold, next.get(), wanted, tick);
    }

    /** A walk to some other cell behind the blocks, off the block and clear of the wanted spot; null when there is none. */
    private Move makeRoom(BreakOuts.Hold hold, Cell block, Cell wanted, long tick) {
        Cell feet = body.pose().cell();
        Set<Cell> pocket = new Egress(crew).pocket(feet);
        if (pocket == null || !looked.add(List.of(hold, feet))) return null;
        Set<Cell> taken = crew.taken(id, tick);
        Set<Cell> room = new TreeSet<>();
        for (Cell c : pocket) {
            if (c.equals(feet) || !hold.inside.contains(c) || taken.contains(c) || c.offset(0, -1, 0).equals(block)) continue;
            if (c.equals(wanted) || c.offset(0, 1, 0).equals(wanted)) continue;
            room.add(c);
        }
        return room.isEmpty() ? null : new Move(Goal.standOn(room), crew.walkRules(tick), Leg.LOOK, "make room to break out");
    }

    private Move leave(BreakOuts.Hold hold, Leg leg, long tick) {
        return new Move(Goal.standOn(hold.exit), crew.walkRules(tick), leg, "walk " + hold.exit.text() + " out");
    }

    private Step giveUp(long tick) {
        stood = null;
        crew.breakOuts.abandon(id, tick);
        return new Again();
    }

    /**
     * An escape walk failed. A fall that did is no way out as things are, so the next one is taken; the walk through
     * the job's own blocks, or to them, is given up. A walk that only looked has nothing to undo. What failed is
     * kept for {@link #retry}.
     */
    void failed(Leg leg, long tick) {
        if (trying != null) failed.add(trying);
        switch (leg) {
            case DROP -> fellShort.add(trying);
            case STAND, EXIT -> giveUp(tick);
            case LOOK -> { }
        }
    }

    /**
     * There is nothing to walk to or to do where the body is ({@code move} is what it would do instead): behind
     * another's break-out it follows it out, and until the way is open helps it where it is in the way; shut in
     * ({@code marooned}), it leaves, by a fall, by what its planner finds or by a break-out of its own. Null:
     * {@code move} stands.
     */
    Step stuck(boolean marooned, Scout.Move move, long tick) {
        trying = null;
        Cell feet = body.pose().cell();
        BreakOuts.Hold other = crew.breakOuts.around(feet);
        if (other != null) {
            boolean open = other.blocks.stream().noneMatch(c -> crew.board.verdict(c) == Verdict.OK);
            // a walk that only follows: when it fails, the one whose break-out it is carries on
            if (open && looked.add(List.of(other))) return leave(other, Leg.LOOK, tick);
            Step help = open ? null : help(other, tick);
            if (help != null) return help;
            // the one it waited for is gone, and the way that served him does not serve this body: it finds its own
            if (!other.out()) return new Wait("waiting_for_break_out");
        }
        if (!marooned) return null;
        Egress egress = new Egress(crew);
        Set<Cell> pocket = pocket(egress, feet);
        if (pocket == null) return null;
        if ((move instanceof Scout.Load || move instanceof Scout.Survey) && chestInside(feet, pocket)) return null;
        BuildTask dig = itsHole(feet) != null ? null : Pillars.down(crew, body, tick); // what it came in over it goes back over
        if (dig != null) return new Edit(dig);
        Move out = toItsHole(feet, pocket, tick);
        if (out == null) out = fillUp(feet, pocket, tick);
        if (out == null) out = drop(egress, feet, pocket, tick);
        if (out == null) out = look(egress, feet, pocket, tick);
        if (out != null) return out;
        boolean deep = crew.wide() && looked.add(tried(Look.DIG, pocket));
        BreakOut.Found found = BreakOut.find(crew, egress, body, pocket, fellShort.contains(tried(Look.FALL, pocket)), deep, tick);
        if (found != null) {
            stood = null;
            crew.breakOuts.start(body, pocket, found);
            return new Again();
        }
        // asked again after a while: another who stood in the way may have moved
        if (crew.wide() && body.inventory().count(ScaffoldPlans.ITEM) > 0 && looked.add(List.of(Look.LID, ground(pocket), tick / LID_AGAIN))) {
            Cell lid = egress.lid(feet, c -> BreakOut.breakable(crew, body, c, tick));
            for (Cell c = lid; c != null; c = c.offset(0, -1, 0)) { // the scaffolding right under it is in the way of arm and eye
                if (!c.equals(lid) && !States.isScaffolding(crew.board.world().state(c))) break;
                if (crew.bodyIn(c, id) || crew.reach().check(body.pose(), Openings.breaking(c)) != null) continue;
                crew.waysOut.mayClimb();
                return new Edit(Openings.breaking(c));
            }
        }
        Move spend = spend(egress, feet, pocket, tick);
        if (spend != null) return spend;
        if (!told) {
            told = true;
            crew.ctx.hub().emit(crew.jobId, "job_shut_in", Map.of("body", id, "cell", feet.text(),
                "why", "no walk, fall or scaffolding leads out, and no block of the job's own may be broken for it"));
        }
        return new Wait("shut_in");
    }

    /** From no cell further off is a chest in reach. */
    private static final int ARM = 6;

    /** A chest of the crew is in reach of some stand it can walk to. */
    /** Where it is shut in there is a box it gets to. */
    boolean boxInside(Cell feet) {
        Set<Cell> pocket = new Egress(crew).pocket(feet);
        return pocket == null || chestInside(feet, pocket);
    }

    private boolean chestInside(Cell feet, Set<Cell> pocket) {
        List<BuildTask> chests = new ArrayList<>();
        for (Cell box : crew.ledger().containerCells()) {
            if (pocket.stream().noneMatch(c -> Math.abs(c.x() - box.x()) <= ARM && Math.abs(c.y() - box.y()) <= ARM && Math.abs(c.z() - box.z()) <= ARM)) continue;
            chests.add(new BuildTask(BuildTask.Kind.USE, box, null, null, Map.of(), null, false, 0, false, false, false, false));
        }
        return !chests.isEmpty() && !crew.reach().spots(feet, chests, Set.of()).spots().isEmpty();
    }
}
