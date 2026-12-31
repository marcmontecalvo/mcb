package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A floor goes on over nothing as a player lays it: a step out over the edge, the next block of the floor under the feet. It is a walk
 * of the body to where that block will be, with this one block to spend; from there it sees the faces of the row it came from, and the
 * cells beside it need no more than that. A scaffold put up from the floor below for each new row took one bot 30 ticks a row and
 * was no work for the other nine (live tower, December 30: 70 blocks a minute in its open halls). Only on a wide site.
 */
final class Ledges {
    /** Blocks along the floor a body goes for one; further off there are others, or the walk there comes first. */
    static final int NEAR = 24;
    /** Blocks to each side that a body reaches from where it has stepped out to. */
    private static final int ROW = 4;
    /** Two bodies do not step out this close to each other: what one lays, the other sees from there. */
    private static final int APART = 6;
    /** So often a cell is stepped out to as things are. */
    private static final int TRIES = 2;
    /** Ticks a cell is a body's while it walks there. */
    private static final int TTL = 200;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private record Out(Cell target, long until) {}

    private final Crew crew;
    private final Map<String, Out> byBody = new HashMap<>();
    private final Map<Cell, Integer> tried = new HashMap<>();

    Ledges(Crew crew) {
        this.crew = crew;
    }

    /** The step out for the nearest of these cells it can be made for, or null. */
    Scout.Dig make(String self, Cell feet, List<BuildTask> tasks, Inventory inv, double within, long tick) {
        return make(self, feet, tasks, inv, within, 0, tick);
    }

    /** The same, only where at least {@code beside} more blocks of the floor go in from there. */
    Scout.Dig make(String self, Cell feet, List<BuildTask> tasks, Inventory inv, double within, int beside, long tick) {
        if (!crew.wide()) return null;
        byBody.values().removeIf(o -> o.until() < tick);
        BuildTask best = null;
        double nearest = Math.min(NEAR, within);
        for (BuildTask t : tasks) {
            Cell c = t.cell();
            if (Math.abs(c.y() + 1 - feet.y()) > Trips.FLOOR / 2) continue;
            double off = Scout.flat(feet, c);
            if (off > nearest || off == nearest && best != null && best.cell().compareTo(c) < 0 || !fits(self, feet, t, inv, beside, tick)) continue;
            best = t;
            nearest = off;
        }
        if (best == null || !crew.claims().claim(ClaimKey.cell(best.cell()), self, tick, TTL)) return null;
        Cell target = best.cell();
        tried.merge(target, 1, Integer::sum);
        byBody.put(self, new Out(target, tick + TTL));
        return new Scout.Dig(target, Goal.standOn(target.offset(0, 1, 0)), rules(best, inv, tick));
    }

    private boolean fits(String self, Cell feet, BuildTask t, Inventory inv, int beside, long tick) {
        Cell c = t.cell();
        String target = crew.board.template().cells().get(c);
        // a plain block, which stands the same however it is put down
        if (t.kind() != BuildTask.Kind.PLACE || !t.structure() || target == null || target.indexOf('[') >= 0 || !t.cost().equals(Map.of(target, 1))) return false;
        if (!inv.has(target, 1) || !crew.reach().world().blocks().foothold(target) || tried.getOrDefault(c, 0) >= TRIES) return false;
        if (crew.claims().heldByOther(ClaimKey.cell(c), self, tick)) return false;
        for (Map.Entry<String, Out> e : byBody.entrySet()) {
            Cell o = e.getValue().target();
            if (!e.getKey().equals(self) && o.y() == c.y() && Scout.flat(o, c) < APART) return false;
        }
        if (!open(c.offset(0, -1, 0)) || !open(c.offset(0, -2, 0))) return false; // a wall is no floor over nothing: it is built from beside it
        if (!open(c) || !open(c.offset(0, 1, 0)) || !open(c.offset(0, 2, 0))) return false;
        for (int[] d : SIDES) {
            Cell floor = c.offset(d[0], 0, d[1]);
            String under = crew.board.world().state(floor);
            if (under != null && States.isSolid(under, crew.board.facts()) && open(floor.offset(0, 1, 0)) && open(floor.offset(0, 2, 0))
                && (beside == 0 || beside(c, d) >= beside) && walkedTo(feet, floor.offset(0, 1, 0))) return true;
        }
        return false;
    }

    /** Blocks of the same row that a body on {@code c} sees the faces for: those behind them are {@code back} from there. */
    private int beside(Cell c, int[] back) {
        int n = 0;
        for (int side = -1; side <= 1; side += 2) for (int i = 1; i <= ROW; i++) {
            Cell next = c.offset(back[1] * side * i, 0, back[0] * side * i);
            String behind = crew.board.world().state(next.offset(back[0], 0, back[1]));
            if (crew.board.template().cells().get(next) != null && open(next) && behind != null && States.isSolid(behind, crew.board.facts())) n++;
        }
        return n;
    }

    /**
     * The body gets to the edge on foot, and not by a long way round. For a piece of floor that nothing led to yet it searched six seconds,
     * found nothing, and went on with the next block of the same piece (live tower, December 30).
     */
    private boolean walkedTo(Cell feet, Cell edge) {
        if (feet.y() == edge.y() && Math.abs(feet.x() - edge.x()) + Math.abs(feet.z() - edge.z()) <= 2) return true; // what it has just laid is on no map yet
        int way = crew.siteWalks.walk(feet, edge);
        return way >= 0 && way <= 2 * NEAR;
    }

    private boolean open(Cell c) {
        return "minecraft:air".equals(crew.board.world().state(c));
    }

    /** The walk places this one block, and may place it where it belongs. */
    private WalkRules rules(BuildTask t, Inventory inv, long tick) {
        WalkRules rules = crew.walkRules(tick);
        Map<String, Integer> kept = new HashMap<>(inv.counts());
        t.cost().forEach((item, n) -> kept.merge(item, -n, Integer::sum));
        // everywhere else it goes on foot: the one block was gone on a step up on the way there, and the floor went on no further
        return rules.withProtected(rules.fixed().but(Set.of(t.cell()), Set.of())).withReserved(kept).withNoFallDamage()
            .withOthers(c -> !c.equals(t.cell()));
    }

    /** A block that is no scaffolding changed: what could not be stepped out to near it may be now. */
    void changed(Cell c) {
        if (!tried.isEmpty()) tried.keySet().removeIf(t -> !t.equals(c) && Math.abs(t.x() - c.x()) <= 1 && Math.abs(t.y() - c.y()) <= 1 && Math.abs(t.z() - c.z()) <= 1);
    }
}
