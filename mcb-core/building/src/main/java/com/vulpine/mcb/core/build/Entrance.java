package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The one way between the ground and the floors of a wide site that have none of their own. A tower is drawn without stairs, its crew climbs what stood for the
 * work, and in the clean-up the last of that came down: six bots were up there and four on the ground, and none of them got to any of the 870 scaffolds that
 * were left (live, January 1). Who stands on the ground with nothing to do puts up a column to the lowest of those floors. The whole crew has it until nothing
 * is left to do up there.
 */
final class Entrance {
    /** A place without a way out of no fewer cells than this is part of the house; a smaller one is a hole somebody gets himself out of. */
    private static final int HOUSE = 500;
    /** The highest column, in blocks. */
    private static final int HIGH = 48;
    /** Ticks until the crew looks for a place again, and until it is looked at whether the column is still needed. */
    private static final long EVERY = 200, STILL = 100;
    /** So many of the open tasks are looked at for whether a floor round them has a way out. */
    private static final int ASKED = 12;
    /** From a stand a body works about so far up and down. */
    private static final int ARM = 4, BESIDE = 2;
    /** Cells a walk over those floors is looked for in. */
    private static final int FAR = 400_000;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final Crew crew;
    private long again = Long.MIN_VALUE, looked = Long.MIN_VALUE;
    private boolean needed = true;

    Entrance(Crew crew) {
        this.crew = crew;
    }

    /** True when {@code body}, which has nothing else to do, is to put up the column. */
    boolean plan(Body body, long tick) {
        if (!crew.wide() || crew.phase() == Phase.SITE || tick < again) return false;
        if (crew.scaffolding.of(body.id()) != null || crew.scaffolding.entering()) return false;
        Cell feet = body.pose().cell();
        int held = body.inventory().count(ScaffoldPlans.ITEM);
        if (held == 0 || crew.waysOut.from(feet, Map.of()) == null) return false;
        again = tick + EVERY;
        List<Cell> column = null;
        Cell exit = null;
        Set<Cell> floors = floors(tick), wanted = wanted(floors, tick), astray = new HashSet<>();
        for (Cell c : floors.stream().sorted(Comparator.comparingInt(Cell::y).thenComparingInt(c -> flat(c, feet)).thenComparing(Comparator.naturalOrder())).toList()) {
            if (c.y() - feet.y() > HIGH) break;
            for (int[] d : SIDES) {
                List<Cell> cells = column(c.offset(d[0], 0, d[1]), held);
                if (cells == null) continue;
                if (!leads(c, wanted, astray)) break;
                column = cells;
                exit = c;
                break;
            }
            if (column != null) break;
        }
        if (column == null) return false;
        needed = true;
        looked = tick;
        return Scaffolder.register(crew, ScaffoldPlans.Plan.entrance(body.id(), exit, column), tick);
    }

    /** The cells to stand in of a house without a way out; empty when there is none. */
    private Set<Cell> floors(long tick) {
        Set<Cell> closed = crew.waysOut.pockets();
        if (closed.size() < HOUSE) { // nobody has asked from in there since something changed
            int asked = 0;
            for (BuildTask t : crew.work(tick).pool().tasks()) {
                if (asked >= ASKED) break;
                for (int dy = 0; dy >= -2; dy--) for (int[] d : SIDES) {
                    Cell c = t.cell().offset(d[0], dy, d[1]);
                    if (asked >= ASKED || !crew.reach().world().standable(c)) continue;
                    asked++;
                    crew.waysOut.from(c, Map.of());
                }
            }
            closed = crew.waysOut.pockets();
        }
        return closed.size() < HOUSE ? Set.of() : new HashSet<>(closed);
    }

    /** Where somebody is up there, and where one stands beside what is left to do: a column to a ledge that leads to neither helps nobody. */
    private Set<Cell> wanted(Set<Cell> floors, long tick) {
        Set<Cell> out = new HashSet<>();
        for (Body b : crew.members().values()) if (floors.contains(b.pose().cell())) out.add(b.pose().cell());
        for (BuildTask t : crew.work(tick).pool().tasks()) {
            for (int dy = -ARM; dy <= 1; dy++) for (int dx = -BESIDE; dx <= BESIDE; dx++) for (int dz = -BESIDE; dz <= BESIDE; dz++) {
                Cell c = t.cell().offset(dx, dy, dz);
                if (floors.contains(c)) out.add(c);
            }
        }
        return out;
    }

    /** A walk leads from {@code c} to one of {@code wanted}; the cells no walk leads on from are added to {@code astray}. */
    private boolean leads(Cell c, Set<Cell> wanted, Set<Cell> astray) {
        if (astray.contains(c)) return false;
        Set<Cell> seen = new HashSet<>();
        if (crew.reach().beyond(List.of(c), Map.of(), astray, FAR, x -> {
            seen.add(x);
            return wanted.contains(x);
        }) != null) return true;
        astray.addAll(seen);
        return false;
    }

    /** The column under {@code side}, its foot first, down to ground with a way out; null when something is in its way, or it takes more than {@code held}. */
    private List<Cell> column(Cell side, int held) {
        if (!open(side) || !open(side.offset(0, 1, 0))) return null;
        List<Cell> cells = new ArrayList<>();
        Cell c = side.offset(0, -1, 0);
        while (open(c) && cells.size() <= HIGH) {
            cells.add(c);
            c = c.offset(0, -1, 0);
        }
        if (cells.isEmpty() || cells.size() > Math.min(HIGH, held)) return null;
        Cell foot = cells.getLast();
        if (!States.sturdyUp(crew.board.world().state(c), crew.board.facts()) || !crew.reach().world().standable(foot) || crew.waysOut.from(foot, Map.of()) == null) return null;
        Collections.reverse(cells);
        return cells;
    }

    /** Free for the column or a body on it; scaffolding that stands there is part of it. */
    private boolean open(Cell c) {
        String state = crew.board.world().state(c);
        if (state == null || crew.ownedByOther(c)) return false;
        return States.isScaffolding(state) || States.AIR.contains(States.parse(state).name());
    }

    /** Nothing is left to do up there. Who still is up there keeps it standing until he is down ({@link WayOut}). */
    boolean over() {
        return !needed;
    }

    /** Looks now and then whether the column is still needed. */
    void look(long tick) {
        Cell exit = crew.scaffolding.entrance();
        if (exit == null || tick - looked < STILL) return;
        looked = tick;
        needed = crew.work(tick).pool().tasks().stream().anyMatch(t -> t.cell().y() >= exit.y() - ARM && !crew.scaffolding.ofEntrance(t.cell()));
    }

    private static int flat(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z());
    }
}
