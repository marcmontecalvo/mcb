package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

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
    /** Digging for two cells this near to each other goes one after the other. */
    private static final int APART = 2 * ROUND;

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
        if (!Egress.room(crew).contains(feet)) return null; // from out there the way in is not found: it comes for something else first
        if (!crew.wide() || t.kind() != BuildTask.Kind.PLACE && !t.bucket() || tried.getOrDefault(target, 0) >= TRIES) return null;
        byBody.keySet().retainAll(crew.members().keySet());
        if (byBody.entrySet().stream().anyMatch(e -> !e.getKey().equals(self) && near(e.getValue().target(), target, APART))) return null;
        Set<Cell> stands = stands(t);
        tried.merge(target, 1, Integer::sum);
        if (stands.isEmpty()) return null;
        byBody.put(self, new Dig(target, stands));
        crew.ctx.hub().emit(crew.jobId, "job_dig_in", Map.of("body", self, "for", target.text(), "stands", stands.size()));
        return new Scout.Dig(target, Goal.standOn(stands), rules(target, tick));
    }

    /** The body is where it was to dig to: the cell it came for; null otherwise. */
    Cell arrived(String id, Cell feet) {
        Dig d = byBody.get(id);
        return d != null && d.stands().contains(feet) ? d.target() : null;
    }

    /** The walk is over, or the cell is done. */
    void over(String id) {
        byBody.remove(id);
    }

    /** A block that is no scaffolding changed: what did not help near it may now. */
    void changed(Cell c) {
        if (tried.isEmpty() || !byBody.isEmpty()) return; // what is dug out and put back is no such change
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

    private boolean open(Cell c) {
        String s = crew.board.world().state(c);
        return s != null && !States.isSolid(s, crew.board.facts()) && !States.FLUIDS.contains(States.parse(s).name());
    }

    private WalkRules rules(Cell target, long tick) {
        WalkRules rules = crew.walkRules(tick);
        Set<Cell> free = new HashSet<>();
        Map<Cell, Double> priced = new HashMap<>();
        for (Cell c : new Box(target.offset(-ROUND, -ROUND, -ROUND), target.offset(ROUND, ROUND, ROUND))) {
            if (c.equals(target) || crew.board.template().cells().get(c) == null) continue;
            boolean stands = crew.board.verdict(c) == Verdict.OK;
            if (stands && !crew.openings.removable(c)) continue;
            free.add(c); // where something is still to come a spare block may stand for now
            if (stands) priced.put(c, PRICE);
        }
        return rules.withProtected(rules.fixed().but(free, Set.of())).withCostly(priced).withNoFallDamage();
    }

    private static boolean near(Cell a, Cell b, int within) {
        return Math.abs(a.x() - b.x()) <= within && Math.abs(a.y() - b.y()) <= within && Math.abs(a.z() - b.z()) <= within;
    }
}
