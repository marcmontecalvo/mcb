package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.rules.Gate;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.scaffold.Columns;
import com.vulpine.mcb.core.build.scaffold.Props;
import com.vulpine.mcb.core.build.scaffold.Towers;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The temporary block for a cell whose state needs a face nothing has there yet (Python's {@code _propped}): of two
 * hoppers that face each other, each is clicked on the side of the other. Scaffolding up to that cell does when there
 * is room for a column, else one spare block against whatever is beside it; it comes down as soon as the cell is in.
 */
final class PropWork {
    /** Spare blocks any body carries or can gather, in Python's order; then whatever plain block the build has over. */
    private static final List<String> SPARE = List.of(ItemIds.DIRT, "minecraft:cobblestone", "minecraft:netherrack");

    private final Crew crew;
    private final WorldView world;
    private final BlockFacts facts;

    PropWork(Crew crew) {
        this.crew = crew;
        this.world = crew.board.world();
        this.facts = crew.board.facts();
    }

    /** No stand anywhere reaches the cell: what it lacks is a face to click, and a body has to put a block there. */
    boolean needed(BuildTask t) {
        return fromAbove(t) || lacksFace(t) && !waits(t);
    }

    /** As {@link #needed}, also of a cell that one still to come would give its face. */
    boolean lacksFace(BuildTask t) {
        return t.kind() == BuildTask.Kind.PLACE && !cells(t).isEmpty();
    }

    /**
     * A lamp one block under a ceiling, with others round it: what stands below it shows its top only to an eye up in that gap. The other face
     * that gives it is the underside of a block in the gap, which is put there through the hole and seen from below.
     */
    boolean fromAbove(BuildTask t) {
        if (t.kind() != BuildTask.Kind.PLACE || !"y".equals(BlockState.property(t.state(), "axis"))) return false;
        Cell gap = t.cell().offset(0, 1, 0);
        return !crew.board.template().blocks().contains(gap) && BlockState.isAir(String.valueOf(world.state(gap)))
            && States.isSolid(world.state(gap.offset(0, 1, 0)), facts) && !crew.scaffolding.tried(t.cell(), List.of(gap));
    }

    private List<Cell> cells(BuildTask t) {
        if (fromAbove(t)) return List.of(t.cell().offset(0, 1, 0));
        Set<Cell> out = new LinkedHashSet<>(Props.propCells(t.cell(), t.state(), world, facts));
        // with nothing beside it to put a block against, a column from the ground still gives the face
        for (Cell c : Props.spots(t.cell(), t.state(), world, facts)) if (!column(c).isEmpty()) out.add(c);
        return List.copyOf(out);
    }

    /**
     * True when a plan for {@code t} that begins where {@code mine} allows was registered for {@code self}. Without that a
     * body that was shut in let go of the plan it could not begin and made it again, thousands of times.
     */
    boolean plan(String self, BuildTask t, Inventory inv, java.util.function.Predicate<Cell> mine, long tick) {
        Plan plan = crew.work(tick).plan();
        ScaffoldPlans.Plan best = null;
        boolean tried = false;
        for (Cell c : cells(t)) {
            if (crew.bodyIn(c, null)) continue;
            ScaffoldPlans.Plan p = prop(self, t.cell(), c, inv, plan);
            if (p != null && !mine.test(p.cells().getFirst())) {
                tried = true;
                continue;
            }
            tried |= p != null && crew.scaffolding.tried(t.cell(), p.cells());
            if (p != null && !crew.scaffolding.tried(t.cell(), p.cells()) && (best == null || p.cells().size() < best.cells().size())) best = p;
        }
        if (best != null) return Scaffolder.register(crew, best, tick);
        if (!tried) crew.scaffolding.lacks(ItemIds.DIRT, 1); // one that was put up and did not help is no want of dirt
        crew.scaffolding.settle(t.cell(), self);
        return false;
    }

    private ScaffoldPlans.Plan prop(String self, Cell target, Cell c, Inventory inv, Plan plan) {
        List<Cell> column = column(c);
        if (!column.isEmpty() && Scaffolder.obtainable(crew, inv, column.size())) {
            return new ScaffoldPlans.Plan(self, target, column, ScaffoldPlans.Kind.PROP, ScaffoldPlans.ITEM);
        }
        // under a ceiling it would be in the way of a cell below it and taken out at once
        if (!c.offset(0, -1, 0).equals(target) && crew.board.verdict(c.offset(0, -1, 0)) == Verdict.PLACE) return null;
        String spare = spare(inv, plan);
        return spare == null ? null : new ScaffoldPlans.Plan(self, target, List.of(c), ScaffoldPlans.Kind.PROP, spare);
    }

    /** The scaffolding from the ground up to {@code c}, which is itself a cell of the template; empty when there is no room for it. */
    private List<Cell> column(Cell c) {
        Cell low = States.sturdyUp(world.state(c.offset(0, -1, 0)), facts) ? c
            : Columns.columnScaffold(c.x(), c.z(), c.y() - 1, world, facts, crew.reserved(), true);
        if (low == null && crew.wide()) return Columns.path(c, world, facts, crew.reserved()); // up beside it, and out under or over it
        if (low == null || c.y() - low.y() >= Towers.MAX_TOWER) return List.of();
        List<Cell> out = new ArrayList<>();
        for (int y = low.y(); y <= c.y(); y++) out.add(new Cell(c.x(), y, c.z()));
        return out;
    }

    private String spare(Inventory inv, Plan plan) {
        Map<String, Integer> stock = crew.stock();
        Set<String> items = new LinkedHashSet<>(SPARE);
        for (String state : crew.board.template().cells().counts().keySet()) {
            String name = States.parse(state).name();
            BlockFacts.Fact f = facts.of(name);
            if (name.equals(state) && name.equals(f.item()) && f.fullCube() && !f.gravity()) items.add(name);
        }
        for (String item : items) {
            if (stock.getOrDefault(item, 0) > plan.unbuilt().getOrDefault(item, 0) && Scaffolder.has(crew, inv, item, 1)) return item;
        }
        return null;
    }

    /**
     * The cell gets its face when cells the build can still place are in, and those that they in turn give theirs (a log
     * on a log on a plank). Cells that only need each other never come in that way.
     */
    private boolean waits(BuildTask t) {
        if (never == null) never = never();
        return !never.contains(t.cell());
    }

    /** The cells that never come in that way: found once for all that one look for towers asks about, there are 20,000 places on a large site. */
    private Set<Cell> never;

    private Set<Cell> never() {
        Map<Cell, String> coming = new HashMap<>();
        Map<Cell, String> stuck = new HashMap<>();
        for (PlaceCell p : crew.whole().places()) {
            if (p.shortOfStock()) continue;
            boolean wants = p.gate() != null || Props.faceless(p.cell(), p.state(), world, facts);
            if (wants) stuck.put(p.cell(), p.state());
            else if (crew.scaffolding.pending(p.cell(), crew.members().keySet())) coming.put(p.cell(), p.state());
        }
        WorldView with = c -> coming.getOrDefault(c, world.state(c));
        // a cell comes in once one near it is in: ring after ring of a floor that is laid from its edge. Asking all of them for every ring took
        // a tenth of what the crew of the tower thought; all are asked again only when no ring goes on
        List<Cell> asked = List.copyOf(stuck.keySet());
        boolean all = true;
        while (true) {
            Map<Cell, String> fresh = new HashMap<>();
            for (Cell c : asked) {
                String s = stuck.get(c);
                if (Gate.check(c, s, with, facts) == null && !Props.faceless(c, s, with, facts)) fresh.put(c, s);
            }
            if (fresh.isEmpty() && all) break;
            fresh.keySet().forEach(stuck::remove);
            coming.putAll(fresh);
            all = fresh.isEmpty();
            asked = all ? List.copyOf(stuck.keySet()) : near(fresh.keySet(), stuck.keySet());
        }
        return stuck.keySet();
    }

    private static final int NEAR = 2;

    /** Those of {@code among} beside one of {@code cells}. */
    private static List<Cell> near(Set<Cell> cells, Set<Cell> among) {
        Set<Cell> out = new LinkedHashSet<>();
        for (Cell c : cells) {
            for (int x = -NEAR; x <= NEAR; x++) for (int y = -NEAR; y <= NEAR; y++) for (int z = -NEAR; z <= NEAR; z++) {
                Cell n = c.offset(x, y, z);
                if (among.contains(n)) out.add(n);
            }
        }
        return List.copyOf(out);
    }
}
