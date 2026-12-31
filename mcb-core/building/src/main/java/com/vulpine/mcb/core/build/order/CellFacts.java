package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.GivenUp;
import com.vulpine.mcb.core.build.rules.ItemCount;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.TemplateCells;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Everything about a template cell that does not depend on the live world, worked out once per job
 * (numbered like the board): the rules run on every board change inside the server tick, and parsing,
 * classifying and costing the same 1,200 states each time would be most of their cost. Kept per kind of cell, not
 * per cell: a box of four million cells has a few hundred kinds.
 */
final class CellFacts {
    final int size;
    /** Template cells that are not air: no scaffold column may pass through them. */
    final Set<Cell> reserved;
    private Set<Cell> footless;
    private final BuildBoard board;
    private final Template template;
    private final TemplateCells cells;
    private final BlockFacts facts;
    private final Kind[] kinds;
    /** The cells placed from an item of their own (a named banner), which cost something else than their kind. */
    private final Map<Integer, Kind> own = new HashMap<>();
    private final BitSet isOwn = new BitSet();
    /** Details that go in with the walls and floors that close round them, or that some of the structure stands on. */
    private final BitSet walled = new BitSet();
    private static final int[][] SIDES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    private final Map<Zone, Zone> zones = new HashMap<>();

    CellFacts(BuildBoard board) {
        this.board = board;
        template = board.template();
        cells = template.cells();
        facts = board.facts();
        size = board.size();
        kinds = cells.kinds().stream().map(target -> Kind.of(target, facts)).toArray(Kind[]::new);
        template.data().forEach((c, data) -> {
            int i = cells.index(c);
            if (i < 0 || data.item() == null) return;
            own.put(i, kinds[cells.kind(i)].from(Materials.cost(board.target(i), data, facts)));
            isOwn.set(i);
        });
        reserved = template.blocks();
        for (int i = 0; i < size; i++) if (kind(i).detail && !kind(i).door && (walledIn(cells.cell(i)) || carries(cells.cell(i)))) walled.set(i);
        // and what they are put against, such as the chest a hopper leads into: they cannot go in before that
        for (int i : walled.stream().toArray()) {
            for (int[] d : SIDES) {
                int beside = cells.index(cells.cell(i).offset(d[0], d[1], d[2]));
                if (beside >= 0 && kind(beside).detail && !kind(beside).door && !kind(beside).passable) walled.set(beside);
            }
        }
    }

    /** Every side of it is a block of the finished build, or the ground under that: whoever comes last does not get to it. */
    private boolean walledIn(Cell c) {
        for (int[] d : SIDES) {
            int beside = cells.index(c.offset(d[0], d[1], d[2]));
            if (beside < 0 ? !(d[1] < 0 && c.y() == template.bounds().min().y()) : kind(beside).passable) return false;
        }
        return true;
    }

    /**
     * A block of the structure stands on it, as dust on the glass or the hoppers of a machine: left to the end with the panes
     * and the furniture it would keep that waiting, and be out of reach behind what goes in meanwhile.
     */
    private boolean carries(Cell c) {
        Cell over = c.offset(0, 1, 0);
        int i = cells.index(over);
        if (i < 0 || !kind(i).structure) return false;
        BlockState state = States.parse(kind(i).place);
        String support = States.supportKind(state, facts);
        return support != null && c.equals(States.supportCell(support, state, over));
    }

    private Kind kind(int i) {
        return isOwn.get(i) ? own.get(i) : kinds[cells.kind(i)];
    }

    /** The state that is placed for the cell (doors closed, a pot without its plant). */
    String placeState(int i) {
        return kind(i).place;
    }

    Map<String, Integer> cost(int i) {
        return kind(i).cost;
    }

    ItemCount item(int i) {
        return kind(i).item;
    }

    boolean airTarget(int i) {
        return kind(i).air;
    }

    boolean fluid(int i) {
        return kind(i).fluid;
    }

    boolean detail(int i) {
        return kind(i).detail && !walled.get(i);
    }

    /** A body, or at least a hand, gets through there when all is built. */
    boolean passable(int i) {
        return kind(i).passable;
    }

    boolean door(int i) {
        return kind(i).door;
    }

    boolean glazing(int i) {
        return kind(i).glazing;
    }

    boolean structure(int i) {
        return kind(i).structure || walled.get(i);
    }

    /** "hoe" / "shovel" for a target that needs that tool's Use, else null. */
    String toolKind(int i) {
        return kind(i).tool;
    }

    boolean insideCorner(int i) {
        return Zones.insideCorner(template, cells.cell(i));
    }

    Zone zone(int i) {
        return zones.computeIfAbsent(Zones.zoneOf(template, cells.cell(i)), z -> z);
    }

    /** What every cell with the same target shares: the mansion's box has 960,000 cells and a few hundred targets. */
    private record Kind(String place, Map<String, Integer> cost, ItemCount item, boolean air, boolean fluid, boolean detail,
                        boolean door, boolean glazing, boolean structure, boolean passable, String tool) {
        /** The same block placed from the items of {@code exact}. */
        Kind from(Map<String, Integer> exact) {
            if (item == null || exact.equals(cost)) return this;
            String key = exact.keySet().stream().filter(i -> ItemKey.id(i).equals(item.item())).findFirst().orElse(item.item());
            return new Kind(place, Collections.unmodifiableMap(exact), new ItemCount(key, item.count()), air, fluid, detail,
                door, glazing, structure, passable, tool);
        }

        static Kind of(String target, BlockFacts facts) {
            String ident = States.parse(target).name();
            // Python's todo carries the placed state: every class test reads it, not the target
            String place = States.placeState(target);
            // the first piece of a plant or a light is as little of the structure as all of it
            boolean tended = Tend.tended(States.parse(target));
            String use = Materials.TOOL_USES.get(ident);
            return new Kind(place, Collections.unmodifiableMap(Materials.cost(target, facts)),
                Materials.itemForState(target, facts), States.AIR.contains(ident),
                States.FLUIDS.contains(States.parse(place).name()), States.isDetail(place) || tended, States.isDoor(place),
                States.isGlazing(place), States.isStructure(place) && !tended, States.templatePassable(target, facts), use == null ? null : use.substring(1));
        }
    }

    GivenUp.Todo todo(int i, Cell c) {
        return new GivenUp.Todo(c, placeState(i));
    }

    /**
     * Where no column goes up beside a floating cell: the template's blocks, and the air the finished shell closes in. One in
     * there is a foothold about to be sealed in ({@link BreakRules}): it came out at once and went up again, for ever.
     * Water that runs is no block: nobody puts it there, and the rim of a fountain hangs over nothing else.
     */
    Set<Cell> footless() {
        if (footless == null) footless = template.blocks().but(cells.where(this::runs), board.sealedAir());
        return footless;
    }

    /** The blocks of the template alone. */
    Set<Cell> drawn() {
        return template.blocks();
    }

    private boolean runs(int i) {
        String target = board.target(i);
        return States.FLUIDS.contains(States.parse(target).name()) && !States.isSource(target);
    }

    /** Template air the finished shell closes in; only needed once a scaffold stands in a template cell. */
    Set<Cell> sealedAir() {
        return board.sealedAir();
    }
}
