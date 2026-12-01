package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Look;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;

/** The world and the body as one step reads them this tick. */
final class StepScene {
    static final double REACH = 4.2;

    final MotorBody body;
    final PlayerPhysics p;
    final RouteGeometry.Reader reader;
    final RouteGeometry geometry;
    final ReachWorld world;
    final Vec eye;

    StepScene(MotorBody body, RouteGeometry.Reader reader, NavTerrain terrain) {
        this.body = body;
        this.p = body.physics();
        this.reader = reader;
        this.geometry = new RouteGeometry(reader);
        this.world = new ReachWorld(terrain.world(), terrain.shapes(), terrain.blocks());
        this.eye = new Vec(p.x(), p.y() + PlayerPhysics.EYE, p.z());
    }

    Map<String, Object> facts(Cell c) {
        return CellFacts.read(reader, c);
    }

    boolean standable(Cell c) {
        return geometry.standable(new RouteMotor.Point(c.x(), c.y(), c.z()));
    }

    /** Sneaking in or on scaffolding drops the body through it. */
    boolean inScaffold(Cell stand) {
        return CellFacts.scaffolding(facts(stand)) || CellFacts.scaffolding(facts(stand.offset(0, -1, 0)));
    }

    boolean sees(Cell cell, Vec point) {
        Look look = world.look(eye, point, false);
        return look != null && look.cell().equals(cell);
    }

    /** Where to look to cut a cell: its centre if in view, else the first face in view. */
    Vec aimAt(Cell cell) {
        Vec centre = Vec.centre(cell);
        if (sees(cell, centre)) return centre;
        for (Face f : Face.values()) {
            Vec point = centre.add(f.dx * .45, f.dy * .45, f.dz * .45);
            if (sees(cell, point)) return point;
        }
        return centre;
    }

    /** What the body looks at right now, within a hand's reach. */
    Look look(boolean holdingScaffold) {
        double yaw = Math.toRadians(p.yaw()), pitch = Math.toRadians(body.pitch()), flat = Math.cos(pitch);
        Vec end = eye.add(-Math.sin(yaw) * flat * REACH, -Math.sin(pitch) * REACH, Math.cos(yaw) * flat * REACH);
        return world.look(eye, end, holdingScaffold);
    }

    /** Distance walked from the middle of the stand toward (dx, dz). */
    double progress(Cell stand, int dx, int dz) {
        return (p.x() - stand.x() - .5) * dx + (p.z() - stand.z() - .5) * dz;
    }

    /** Walks toward a point, turning first while it is more than {@code within} degrees off. */
    Controls toward(double x, double z, double speed, double within, boolean sneak) {
        return along(x - p.x(), z - p.z(), speed, within, sneak);
    }

    Controls along(double dx, double dz, double speed, double within, boolean sneak) {
        double turn = Aim.turnTo(p, dx, dz);
        return new Controls(Math.abs(turn) < within ? speed : 0, Aim.clamp(turn), false, false, sneak);
    }
}
