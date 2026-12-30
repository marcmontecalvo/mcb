package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.nav.StepRules;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;

/** The placing half of a step (all but the scaffold drop): what to click for a cell, and from where on the stand. */
final class StepPlaces {
    /** Of the full speed, what is left while sneaking. */
    private static final double SNEAK = .3;
    /** How high in its cell a scaffolding's side can be clicked. */
    private static final double PLATE = .94;

    private static final Face[] SIDES = {Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST};

    private final StepOrder order;
    private final Cell source;
    private final Set<Cell> scaffold;
    private final boolean pillar;
    private final Approach approach = new Approach();

    StepPlaces(StepOrder order) {
        this.order = order;
        source = order.source().cell();
        scaffold = Set.copyOf(order.scaffold());
        pillar = order.kind().equals("pillar");
    }

    boolean isScaffold(Cell cell) { return scaffold.contains(cell); }

    /** The carried block to place here, or null when the walk must keep what is left. */
    String material(StepScene s, Cell cell) {
        var has = s.body.inventory();
        List<String> choices = isScaffold(cell) ? List.of(ItemIds.SCAFFOLDING) : order.rules().materials();
        return StepRules.spendable(choices, order.rules().reserve(), has::count);
    }

    Act place(StepScene s, Cell cell, String item, int tick) {
        var facts = s.facts(cell);
        boolean replace = CellFacts.cover(facts);
        if (!CellFacts.empty(facts) && !CellFacts.lava(facts) && !replace) return Act.fail("native_placement_not_empty");
        int dx = cell.x() - source.x(), dz = cell.z() - source.z();
        int beside = Math.abs(dx) + Math.abs(dz);
        Cell under = cell.offset(0, -1, 0);
        var underFacts = s.facts(under);
        boolean below = CellFacts.sturdy(underFacts) || CellFacts.fullTop(underFacts);
        boolean onScaffold = CellFacts.scaffolding(s.facts(source.offset(0, -1, 0)));
        boolean floorLevel = cell.y() == source.y() - 1 && beside == 1;
        if (!pillar && order.rules().allowBridge() && isScaffold(cell) && onScaffold && floorLevel
            && (!below || CellFacts.scaffolding(underFacts))) {
            return extend(s, dx, dz, item);
        }
        // A plain click on scaffolding goes sideways or up; a sneaking one places on the clicked face.
        boolean stack = below && isScaffold(cell) && CellFacts.scaffolding(underFacts);
        if (stack && !pillar && onScaffold) return Act.fail("native_scaffold_redirect");
        boolean sneakOk = !s.inScaffold(source);
        Cell expected = under;
        Face face = Face.UP;
        Vec aim = new Vec(cell.x() + .5, cell.y() + (replace ? .05 : -.001), cell.z() + .5);
        boolean side = false;
        if (!below) {
            expected = source.offset(0, -1, 0);
            boolean fromSource = order.rules().allowBridge() && floorLevel && open(s, under) && CellFacts.sturdy(s.facts(expected));
            if (fromSource) {
                face = toward(dx, dz);
            } else {
                face = order.rules().allowBridge() ? wall(s, cell) : null;
                // Nothing to click: with the base unseen the cell cannot be judged at all, else the anchor went away.
                if (face == null) return Act.fail(underFacts == null ? "native_edit_geometry_unknown" : "native_placement_anchor_changed");
                expected = face.opposite().step(cell);
                side = true;
            }
            // a scaffolding's side is open but for the plate under its top: a look at the middle goes through
            double high = CellFacts.scaffolding(s.facts(expected)) ? PLATE : .5;
            aim = new Vec(expected.x() + .5 + face.dx * .499, (side ? expected : cell).y() + high, expected.z() + .5 + face.dz * .499);
        }
        // Below the feet the face to click, top or side, is only in sight from the edge: the body leans out to it.
        boolean edge = !pillar && cell.y() < source.y() && beside == 1;
        double progress = s.progress(source, dx, dz);
        if (edge && progress < .6) {
            if (approach.stalled(progress, tick)) return Act.fail("native_placement_no_progress");
            // no sneaking on scaffolding: it goes as slowly as if it did, or it runs over the rim
            return Act.move(s.along(dx, dz, sneakOk ? 1 : SNEAK, 8, sneakOk));
        }
        if (!pillar && cell.y() >= source.y() && progress > .1) {
            return Act.move(s.toward(source.x() + .5, source.z() + .5, 1, 8, sneakOk));
        }
        return Act.click(new Act.Click(aim, expected, face, replace, edge && sneakOk, stack, item));
    }

    /** Off a scaffolding floor: click its top, not sneaking; the item extends sideways the way the body faces. */
    private Act extend(StepScene s, int dx, int dz, String item) {
        Vec aim = sideways(s, dx, dz);
        if (aim == null) return Act.move(s.toward(source.x() + .5 - dx * .15, source.z() + .5 - dz * .15, .5, 8, false));
        return Act.click(new Act.Click(aim, source.offset(0, -1, 0), Face.UP, false, false, false, item));
    }

    /** A point on the floor's top that makes the look face (dx, dz); null when the eye is too near it or off to a side. */
    private Vec sideways(StepScene s, int dx, int dz) {
        Vec eye = s.eye;
        double x = dx != 0 ? source.x() + .5 + dx * .45 : Math.clamp(eye.x(), source.x() + .1, source.x() + .9);
        double z = dz != 0 ? source.z() + .5 + dz * .45 : Math.clamp(eye.z(), source.z() + .1, source.z() + .9);
        double forward = (x - eye.x()) * dx + (z - eye.z()) * dz;
        double off = dx != 0 ? Math.abs(z - eye.z()) : Math.abs(x - eye.x());
        return forward < .15 || off > .5 * forward ? null : new Vec(x, source.y() - .001, z);
    }

    private boolean open(StepScene s, Cell cell) {
        var facts = s.facts(cell);
        return CellFacts.empty(facts) || CellFacts.lava(facts) || CellFacts.cover(facts) || CellFacts.flower(facts);
    }

    /** The face of a full cube beside the cell that looks into it. */
    private Face wall(StepScene s, Cell cell) {
        for (Face f : SIDES) if (CellFacts.cube(s.facts(f.step(cell)))) return f.opposite();
        return null;
    }

    static Face toward(int dx, int dz) {
        return dx == 1 ? Face.EAST : dx == -1 ? Face.WEST : dz == 1 ? Face.SOUTH : Face.NORTH;
    }

    /** Starts the next cell's approach from nothing. */
    void next() { approach.reset(); }
}
