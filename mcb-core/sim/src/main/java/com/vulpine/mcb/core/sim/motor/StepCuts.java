package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.TerrainBlocks;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Look;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The cutting half of a step: which cells may be cut now, with what, and what the body's ray really meets. */
final class StepCuts {
    private static final List<String> TIERS = List.of("wooden", "golden", "stone", "iron", "diamond", "netherite");
    private static final Set<String> BREAKABLE = Set.copyOf(TerrainBlocks.BREAKABLE);
    private static final Face[] AROUND = {Face.UP, Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST};

    private final StepOrder order;
    private final Cell source, target;
    private final Set<Cell> byHand = new HashSet<>();
    private int handTicks;

    StepCuts(StepOrder order) {
        this.order = order;
        source = order.source().cell();
        target = order.target().cell();
    }

    /** Digging without a tool takes its vanilla time on top of the step's own limit. */
    int handTicks() { return handTicks; }

    Act cut(StepScene s, Cell cell) {
        var facts = s.facts(cell);
        boolean downward = order.kind().equals("downward");
        // Scaffolding senses as empty collision but is cut like any block of the list.
        if (!(CellFacts.cube(facts) || CellFacts.scaffolding(facts)) || !BREAKABLE.contains(CellFacts.block(facts))) {
            return Act.fail("native_cut_not_permitted");
        }
        if (downward && !CellFacts.cube(s.facts(target.offset(0, -1, 0)))) return Act.fail("native_downward_landing_changed");
        if (downward && dropHurts(s)) return Act.fail("route_drop_hurts");
        for (Face f : AROUND) if (!CellFacts.dry(s.facts(f.step(cell)))) return Act.fail("native_cut_neighbor_unsafe");
        return Act.click(new Act.Click(s.aimAt(cell), cell, null, false, false, false, tool(s, cell)));
    }

    /** A fall of more than the one block cut out costs health; true when it would leave too little. */
    private boolean dropHurts(StepScene s) {
        if (source.y() - target.y() <= 1) return false;
        var from = new RouteMotor.Point(target.x() + .5, source.y(), target.z() + .5);
        var to = new RouteMotor.Point(target.x() + .5, target.y(), target.z() + .5);
        FallDamage.Body body = s.body.condition().fall();
        return !FallDamage.leaves(body, s.geometry.fallDamage(from, to, body));
    }

    /** The cell the body's ray may dig now: the one aimed at, another planned cut before it, or a plant in the way. */
    Cell dug(StepScene s, Cell cell, Look look, Set<String> protectedBlocks) {
        if (look == null) return null;
        Cell met = look.cell();
        if (met.equals(cell)) return cell;
        var facts = s.facts(met);
        if (protectedBlocks.contains(CellFacts.block(facts))) return null;
        boolean planned = order.breaks().contains(met) && CellFacts.cube(facts) && BREAKABLE.contains(CellFacts.block(facts)) && safe(s, met);
        return planned || plant(s, met) ? met : null;
    }

    boolean plant(StepScene s, Cell cell) {
        return CellFacts.cover(s.facts(cell)) || CellFacts.flower(s.facts(cell));
    }

    private boolean safe(StepScene s, Cell cell) {
        for (Face f : AROUND) if (!CellFacts.dry(s.facts(f.step(cell)))) return false;
        return !CellFacts.falling(s.facts(Face.UP.step(cell)));
    }

    /** The exact tool the walk chose, else the cheapest of the block's usual kind (as StepMotor), else the bare hand (null). */
    String tool(StepScene s, Cell cell) {
        String block = CellFacts.block(s.facts(cell));
        Inventory has = s.body.inventory();
        String exact = order.tools().get(block);
        if (exact != null && has.has(exact, 1)) return exact;
        String usual = TerrainBlocks.defaultTool(block);
        for (String tier : TIERS) {
            String tool = usual.replace("iron", tier);
            if (has.has(tool, 1)) return tool;
        }
        if (byHand.add(cell)) {
            String state = s.world.state(cell);
            double slow = s.world.blocks().harvestable(state, null) ? 30 : 100;
            handTicks += (int) Math.ceil(Math.max(0, s.world.blocks().hardness(state)) * slow);
        }
        return null;
    }
}
