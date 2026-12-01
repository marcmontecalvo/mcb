package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;

/**
 * A scaffolding column let down from above: five blocks of crane behind and over the stand, then every
 * further block is hung under the crane's end, where nothing holds it, and falls onto the column below.
 */
final class ScaffoldDrop {
    private static final Face[] SIDES = {Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST};
    private static final int CRANE = RoutePlanner.SCAFFOLD_DROP_CRANE, RIM = 4;

    private final Cell source, target, behind;
    private final int dx, dz;
    private final Approach approach = new Approach();

    ScaffoldDrop(StepOrder order) {
        source = order.source().cell();
        target = order.target().cell();
        dx = target.x() - source.x();
        dz = target.z() - source.z();
        behind = source.offset(-dx, 0, -dz);
    }

    /** Where the placed block appears: the crane's own cells, then always under the crane's end. */
    Cell appears(int index, Cell cell) {
        return index < CRANE ? cell : target.offset(0, source.y() + 1 - target.y(), 0);
    }

    static int wait(Cell source, int index, Cell cell) {
        return index < CRANE ? 15 : Math.max(25, (int) Math.ceil(fall(source, cell)) + 20);
    }

    /** What these places add to the step's time limit. */
    static int extraTicks(StepOrder order) {
        int extra = 0;
        for (int i = 0; i < order.places().size(); i++) {
            extra += 15 + (i < CRANE ? 0 : (int) Math.ceil(fall(order.source().cell(), order.places().get(i))));
        }
        return extra;
    }

    private static double fall(Cell source, Cell cell) {
        return RoutePlanner.fallTicks(Math.max(0, source.y() + 1 - cell.y()));
    }

    Act place(StepScene s, int index, Cell cell, String item, int tick) {
        if (!CellFacts.cube(s.facts(source.offset(0, -1, 0))) || !CellFacts.cube(s.facts(behind.offset(0, -1, 0)))) {
            return Act.fail("native_placement_anchor_changed");
        }
        boolean sneakOk = !s.inScaffold(source);
        Act.Click click = index >= CRANE ? null : crane(index, sneakOk, item);
        if (click == null) {
            String why = shaftBlocked(s, cell);
            if (!why.isEmpty()) return Act.fail(why);
            Cell end = end();
            click = new Act.Click(new Vec(end.x() + .5, end.y() + .001, end.z() + .5), end, Face.DOWN, false, sneakOk, false, item);
        } else if (index > 0 && !CellFacts.scaffolding(s.facts(click.expected()))) {
            return Act.fail("native_placement_anchor_changed");
        }
        double progress = s.progress(source, dx, dz);
        if (index < RIM) {
            if (progress < -.1 || progress > .35) {
                return Act.move(s.toward(source.x() + .5 + dx * .1, source.z() + .5 + dz * .1, .5, 8, sneakOk));
            }
        } else if (progress < .65) {
            if (approach.stalled(progress, tick)) return Act.fail("native_placement_no_progress");
            return Act.move(s.toward(source.x() + .5 + dx * .75, source.z() + .5 + dz * .75, 1, 8, sneakOk));
        }
        return Act.click(click);
    }

    /** The crane's end, over the drop. */
    private Cell end() {
        return new Cell(target.x(), source.y() + 2, target.z());
    }

    private Act.Click crane(int index, boolean sneakOk, String item) {
        if (index == 0) {
            Cell floor = behind.offset(0, -1, 0);
            return new Act.Click(new Vec(behind.x() + .5, source.y() - .001, behind.z() + .5), floor, Face.UP, false, false, false, item);
        }
        // 1 and 2 stack up behind; 3 reaches over the stand; 4 from the rim reaches over the drop.
        Cell anchor = index < RIM ? behind.offset(0, Math.min(index - 1, 2), 0) : source.offset(0, 2, 0);
        Vec aim = new Vec(anchor.x() + .5 + dx * .499, anchor.y() + (index < RIM ? .5 : .35), anchor.z() + .5 + dz * .499);
        return new Act.Click(aim, anchor, StepPlaces.toward(dx, dz), false, index >= 3 && sneakOk, false, item);
    }

    private String shaftBlocked(StepScene s, Cell cell) {
        if (!CellFacts.scaffolding(s.facts(end())) || !CellFacts.sturdy(s.facts(cell.offset(0, -1, 0)))) {
            return "native_placement_anchor_changed";
        }
        Cell drop = end().offset(0, -1, 0);
        var facts = s.facts(drop);
        if (facts == null) return "native_edit_geometry_unknown";
        if (!CellFacts.empty(facts) && !CellFacts.cover(facts)) return "native_placement_not_empty";
        for (Face f : SIDES) if (CellFacts.scaffolding(s.facts(f.step(drop)))) return "native_scaffold_redirect";
        return "";
    }

    void next() { approach.reset(); }
}
