package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.StepShape;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.nav.Spot;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.nav.StepRules;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Look;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One planned terrain edit made by hand: cut, then place, each seen and reached for real, one after the other.
 * It runs the mod's StepMotor rules (that class is Minecraft-typed and cannot be loaded here); refusals and
 * failures carry its codes.
 */
final class StepDriver {
    private record Op(boolean place, Cell cell) { }

    private static final int SETTLE = 6, DEAD = 60, BLIND = 30;

    private final StepOrder order;
    private final StepRules rules;
    private final MotorBody body;
    private final NavTerrain terrain;
    private final Cell source, target;
    private final boolean pillar, downward, drop;
    private final List<Op> ops = new ArrayList<>();
    private final StepCuts cuts;
    private final StepPlaces places;
    private final ScaffoldDrop shaft;
    private final int extraTicks;
    private final Set<Cell> dug = new LinkedHashSet<>(), broken = new LinkedHashSet<>(), placed = new LinkedHashSet<>();
    private final Set<Cell> watchFalling = new HashSet<>();

    private int ticks = -1, index, issuedAt, settleUntil = -1, deadTicks, blind;
    private boolean issued, launched, ready;
    private String placing = "", failure = "";
    private double tilt, anchorX = Double.NaN, anchorY, anchorZ;

    StepDriver(StepOrder order, MotorBody body, NavTerrain terrain) {
        this.order = order;
        this.rules = order.rules();
        this.body = body;
        this.terrain = terrain;
        source = order.source().cell();
        target = order.target().cell();
        pillar = order.kind().equals("pillar");
        downward = order.kind().equals("downward");
        drop = order.kind().equals("scaffold_drop");
        String refusal = refusal();
        if (!refusal.isEmpty()) throw new IllegalArgumentException(refusal);
        for (Cell c : order.breaks()) ops.add(new Op(false, c));
        for (Cell c : order.places()) ops.add(new Op(true, c));
        // Highest first, so each cut exposes the next and nothing is mined through.
        if (order.kind().equals("descend")) ops.sort(Comparator.comparingInt((Op o) -> o.cell().y()).reversed());
        cuts = new StepCuts(order);
        places = new StepPlaces(order);
        shaft = drop ? new ScaffoldDrop(order) : null;
        extraTicks = drop ? ScaffoldDrop.extraTicks(order) : 0;
    }

    private String refusal() {
        int cutCount = order.breaks().size(), placeCount = order.places().size();
        if (cutCount > rules.breakBudget() || placeCount > rules.placeBudget() || (cutCount > 0 && !rules.allowBreak())
            || (placeCount > 0 && !rules.allowPlace())) return "native_step_budget";
        String shape = StepShape.refusal(order.kind(), xyz(source), xyz(target), order.breaks().stream().map(StepDriver::xyz).toList(),
            order.places().stream().map(StepDriver::xyz).toList(), order.scaffold().stream().map(StepDriver::xyz).toList());
        if (!shape.isEmpty()) return shape;
        if (pillar && (!rules.allowPillar() || order.exit() == null)) return "native_pillar_plan";
        if (order.kind().equals("step") && placeCount > rules.maxSupportStack()) return "native_step_shape";
        for (Cell c : order.breaks()) if (rules.protectedCells().contains(c)) return "native_step_protected_or_bounds";
        for (Cell c : order.places()) if (rules.protectedCells().contains(c)) return "native_step_protected_or_bounds";
        boolean scaffoldOnly = order.scaffold().containsAll(order.places());
        return rules.materials().isEmpty() && !scaffoldOnly ? "native_step_materials" : "";
    }

    private static int[] xyz(Cell c) { return new int[] {c.x(), c.y(), c.z()}; }

    boolean active() { return !ready && failure.isEmpty(); }

    boolean ready() { return ready; }

    String failure() { return failure; }

    void stop(String why) { failure = why; }

    /** Degrees the view tilts this tick. */
    double tilt() { return tilt; }

    List<Cell> placed() { return List.copyOf(placed); }

    List<Cell> broken() { return List.copyOf(broken); }

    Controls tick(RouteGeometry.Reader reader) {
        ticks++;
        tilt = 0;
        var s = new StepScene(body, reader, terrain);
        String why = interrupted(s);
        if (!why.isEmpty()) return fail(why);
        if (index >= ops.size()) return finish(s);
        Op op = ops.get(index);
        var facts = s.facts(op.cell());
        if (facts == null) return fail("native_edit_geometry_unknown");
        if (rules.protectedBlocks().contains(CellFacts.block(facts))) return fail("native_edit_protected");
        if (!op.place() && settling(op.cell(), CellFacts.empty(facts))) return Controls.STOP;
        if (complete(s, op)) return next(s, op, CellFacts.block(facts));
        if (issued && op.place()) return awaitPlace(s, op);
        if (!pillar && (!s.p.onGround() || !footing(s, op))) return fail("native_edit_stance_changed");
        return work(s, op);
    }

    private String interrupted(StepScene s) {
        PlayerPhysics p = s.p;
        if (ticks > rules.tickLimit() + cuts.handTicks() + extraTicks) return "native_step_deadline";
        double off = Math.hypot(p.x() - source.x() - .5, p.z() - source.z() - .5);
        if (off > (pillar ? .45 : .85) || p.y() < (downward ? target : source).y() - .2 || p.y() > source.y() + (pillar ? 1.4 : .2)) {
            return "native_step_displaced";
        }
        if (dead(p)) return "native_step_no_progress";
        for (Cell c : dug) if (CellFacts.empty(s.facts(c))) broken.add(c);
        if (!pillar) return "";
        double head = p.y() + PlayerPhysics.HEIGHT + (launched ? 0 : 1.3);
        if (!s.geometry.clear(p.x(), p.z(), p.y(), head)) return "native_pillar_headroom_changed";
        return exitOpen(s) ? "" : "native_pillar_exit_changed";
    }

    /** Neither moving nor working toward an edit for three seconds. */
    private boolean dead(PlayerPhysics p) {
        double moved = Math.sqrt(sq(p.x() - anchorX) + sq(p.y() - anchorY) + sq(p.z() - anchorZ));
        if (issued || !(moved < .05)) {
            deadTicks = 0;
            anchorX = p.x();
            anchorY = p.y();
            anchorZ = p.z();
            return false;
        }
        return ++deadTicks > DEAD;
    }

    private static double sq(double v) { return v * v; }

    /** A tower going on up, or ending on its own top, needs its exit only clear; any other exit must carry the body. */
    private boolean exitOpen(StepScene s) {
        Spot exit = order.exit();
        Cell cell = exit.cell();
        boolean climbOn = cell.x() == target.x() && cell.z() == target.z() && (cell.y() == target.y() + 1 || cell.y() == target.y());
        if (climbOn) return s.geometry.clear(cell.x() + .5, cell.z() + .5, cell.y(), cell.y() + PlayerPhysics.HEIGHT);
        var point = new RouteMotor.Point(exit.x(), exit.y(), exit.z());
        return s.geometry.standable(point) || s.geometry.climbable(point);
    }

    private Controls finish(StepScene s) {
        PlayerPhysics p = s.p;
        boolean landed = p.onGround() && Math.abs(p.y() - target.y()) <= .1;
        if (downward) {
            if (!s.standable(target)) return fail("native_downward_landing_changed");
            if (!landed) {
                // An off-centre body still stands on the neighbour's edge: walk over the hole.
                double x = target.x() + .5, z = target.z() + .5;
                return p.onGround() && Math.hypot(x - p.x(), z - p.z()) >= .15 ? s.toward(x, z, .5, 30, false) : Controls.STOP;
            }
        }
        if (pillar) {
            if (!s.standable(target)) return fail("native_pillar_landing_changed");
            if (!landed) {
                if (p.onGround()) return fail("native_pillar_landing_changed");
                return Controls.STOP;
            }
        }
        ready = true;
        return Controls.STOP;
    }

    /** A cut under sand or gravel is only trusted once nothing has fallen into it for a moment. */
    private boolean settling(Cell cell, boolean empty) {
        if (!empty || !watchFalling.contains(cell)) {
            settleUntil = empty ? settleUntil : -1;
            return false;
        }
        if (settleUntil < 0) settleUntil = ticks + SETTLE;
        if (ticks < settleUntil) return true;
        settleUntil = -1;
        watchFalling.remove(cell);
        return false;
    }

    private boolean complete(StepScene s, Op op) {
        var facts = s.facts(op.cell());
        if (!op.place()) return CellFacts.empty(facts);
        if (drop && index >= RoutePlanner.SCAFFOLD_DROP_CRANE) return CellFacts.settledScaffold(facts);
        return drop || places.isScaffold(op.cell()) ? CellFacts.scaffolding(facts) : CellFacts.cube(facts);
    }

    private Controls next(StepScene s, Op op, String block) {
        if (op.place()) {
            if (!issued || !placing.equals(block)) return fail("native_placement_changed");
            placed.add(op.cell());
        } else if (dug.contains(op.cell())) {
            broken.add(op.cell());
        }
        index++;
        issued = false;
        placing = "";
        places.next();
        if (drop) shaft.next();
        return Controls.STOP.withSneak(drop && index >= 3 && !s.inScaffold(source));
    }

    private Controls awaitPlace(StepScene s, Op op) {
        if (ticks - issuedAt > (drop ? ScaffoldDrop.wait(source, index, op.cell()) : 15)) return fail("native_placement_not_observed");
        return Controls.STOP.withSneak((drop ? index >= 3 : !pillar) && !s.inScaffold(source));
    }

    /** In a scaffolding cell a body stands as on a floor, and a block in its own column is cut from the cube under it. */
    private boolean footing(StepScene s, Op op) {
        return s.standable(source) || s.geometry.standable(new RouteMotor.Point(source.x(), source.y() - RoutePlanner.LOW, source.z())) // on a path
            || CellFacts.scaffolding(s.facts(source))
            || (!op.place() && CellFacts.cube(s.facts(source.offset(0, -1, 0)))
                && (op.cell().equals(source) || op.cell().equals(source.offset(0, 1, 0))));
    }

    private Controls work(StepScene s, Op op) {
        Cell cell = op.cell();
        Act act;
        if (!op.place()) {
            act = cuts.cut(s, cell);
            if (CellFacts.falling(s.facts(Face.UP.step(cell)))) watchFalling.add(cell);
        } else {
            if (!drop && CellFacts.flower(s.facts(cell))) return punch(s, cell);
            String item = places.material(s, cell);
            if (item == null) return fail("native_material_reserve");
            act = drop ? shaft.place(s, index, cell, item, ticks) : places.place(s, cell, item, ticks);
        }
        if (!act.failure().isEmpty()) return fail(act.failure());
        return act.move() != null ? act.move() : click(s, op, act.click());
    }

    /** Breaks a flower standing where a block goes. */
    private Controls punch(StepScene s, Cell cell) {
        Aim aim = Aim.at(s.p, body.pitch(), com.vulpine.mcb.core.reach.Vec.centre(cell));
        if (aim.on()) body.dig(cell, null);
        return hold(aim, false, false);
    }

    private Controls click(StepScene s, Op op, Act.Click click) {
        if (s.eye.distance(click.aim()) > StepScene.REACH) return fail("native_edit_out_of_reach");
        Aim aim = Aim.at(s.p, body.pitch(), click.aim());
        Look look = s.look(op.place() && places.isScaffold(op.cell()));
        return op.place() ? put(s, op, click, aim, look) : mine(s, op, aim, look, click);
    }

    private Controls mine(StepScene s, Op op, Aim aim, Look look, Act.Click click) {
        Cell at = aim.on() ? cuts.dug(s, op.cell(), look, rules.protectedBlocks()) : null;
        if (aim.on() && at == null) {
            if (++blind > BLIND) return fail("native_edit_occluded");
            return hold(aim, false, false);
        }
        blind = 0;
        if (at == null) return hold(aim, false, false);
        boolean plant = cuts.plant(s, at);
        if (!plant) {
            dug.add(at);
            issued = true;
        }
        body.dig(at, plant ? null : at.equals(op.cell()) ? click.item() : cuts.tool(s, at));
        return hold(aim, false, false);
    }

    private Controls put(StepScene s, Op op, Act.Click click, Aim aim, Look look) {
        boolean hit = look != null && ((look.cell().equals(click.expected()) && (click.face() == null || look.face() == click.face()))
            || (click.replace() && look.cell().equals(op.cell())));
        boolean jump = false;
        if (pillar) {
            jump = !launched && s.p.onGround() && aim.on() && hit && Math.hypot(s.p.vx(), s.p.vz()) < .03;
            launched |= jump;
            // Up and still rising: the block goes under the feet.
            hit &= s.p.y() >= source.y() + 1 && s.p.vy() >= .01;
        }
        boolean use = aim.on() && hit;
        if (use) {
            issued = true;
            issuedAt = ticks;
            placing = click.item();
            body.put(drop ? shaft.appears(index, op.cell()) : op.cell(), click.item());
        }
        return hold(aim, jump, click.sneak() || (use && click.stack()));
    }

    private Controls hold(Aim aim, boolean jump, boolean sneak) {
        tilt = aim.tilt();
        return new Controls(0, aim.turn(), jump, false, sneak);
    }

    private Controls fail(String why) {
        stop(why);
        return Controls.STOP;
    }
}
