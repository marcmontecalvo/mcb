package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The live fight op on one animal or mob: it ends with the target dead or past the radius, the body too weak, the time
 * up or no way to it; until then it walks at the target and strikes whenever the blow is charged. A mob strikes back
 * on its own tick ({@link SimMob}); nothing else does.
 */
final class SimFight {
    private static final double STRONG = .9, ATTACK_EXHAUSTION = .1, CLOSING = 1;
    /** A shove comes after the walk stalled against the animal: the blow is fully charged by then. */
    private static final int CHARGED = 100;
    private static final int GIVE_UP = 40, REPLAN = 20, CHASE = 24, TURN = 60;
    private static final int[][] WAYS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final SimBody body;
    private final FightOrder order;
    private final SimCreature target;
    private String weapon;
    private int ticks, charged, hits;
    private double dealt, closest = FightReport.NONE;
    private boolean killed;
    private FightReport.At where;
    private Controls controls = Controls.STOP;
    private List<Cell> path = List.of();
    private int pathTick, lostAt = -1;
    private double lostDistance;

    SimFight(SimBody body, FightOrder order, SimCreature target) {
        this.body = body;
        this.order = order;
        this.target = target;
        pathTick = -REPLAN;
        hold();
    }

    /** Holds the ordered weapon while carried, else the best one; a change makes the next blow charge afresh. */
    private void hold() {
        String best = order.weapon() != null && body.items().count(order.weapon()) > 0 ? order.weapon() : SimWeapons.best(body.items());
        if (Objects.equals(best, weapon)) return;
        weapon = best;
        charged = 0;
        body.hold(best);
    }

    /** What the fight counted so far. Crits are not simulated, and no arrows fly. */
    FightReport report() {
        return new FightReport(killed ? 1 : 0, killed, where, hits, 0, Math.round(dealt * 10) / 10.0, 0, ticks, closest, "");
    }

    /** What the body holds this tick. */
    Controls controls() { return controls; }

    /** Null while it runs, "done", or why it ended. */
    String tick() {
        ticks++;
        charged++;
        controls = Controls.STOP;
        if (body.vitals().health() <= order.floor()) return "low_health";
        if (ticks > order.maxTicks()) return "timeout";
        if (target == null || target.health() <= 0) return "done";
        Pose pose = body.pose();
        double distance = new Vec(pose.x(), pose.y(), pose.z()).distance(target.at());
        if (closest == FightReport.NONE || distance < closest) closest = distance;
        if (distance > order.radius()) return "done";
        hold();
        if (BodyOps.touches(body, target) != null) return approach(distance);
        lostAt = -1;
        controls = face(target.at(), 0, false);
        if (SimWeapons.strength(weapon, charged) > STRONG) strike();
        return killed ? "done" : null;
    }

    /**
     * One charged blow at an animal in the way, with whatever is in hand: it runs off, or dies and drops its loot.
     * "" when it landed, else not_found, out_of_reach or no_line_of_sight.
     */
    static String shove(SimBody body, String id) {
        SimAnimal animal = body.sim().animal(id);
        if (animal == null) return SimReasons.NOT_FOUND;
        String why = BodyOps.touches(body, animal);
        if (why != null) return why;
        String weapon = body.held();
        body.exhaust(ATTACK_EXHAUSTION);
        for (int i = SimWeapons.wear(weapon); i > 0; i--) body.items().wear(weapon);
        if (animal.hit(SimWeapons.damage(weapon, CHARGED))) {
            body.sim().remove(animal);
            body.sim().world().drop(animal.feet(), animal.killed(), body.items());
        }
        return "";
    }

    private void strike() {
        double damage = SimWeapons.damage(weapon, charged);
        charged = 0;
        body.exhaust(ATTACK_EXHAUSTION);
        for (int i = SimWeapons.wear(weapon); i > 0; i--) body.items().wear(weapon);
        hits++;
        dealt += damage;
        if (!target.hit(damage)) return;
        killed = true;
        where = new FightReport.At(target.at().x(), target.at().y(), target.at().z());
        body.sim().remove(target);
        body.sim().world().drop(target.feet(), target.killed(), body.items());
    }

    /** A step along the way to it; with none the body holds still and lets it come for a while. */
    private String approach(double distance) {
        if (ticks - pathTick >= REPLAN) {
            path = new ArrayList<>(way(body.feet(), target.feet()));
            pathTick = ticks;
        }
        while (!path.isEmpty() && near(path.getFirst())) path.removeFirst();
        if (path.isEmpty()) {
            if (lostAt < 0 || distance <= lostDistance - CLOSING) {
                lostAt = ticks;
                lostDistance = distance;
                pathTick = -REPLAN;
            }
            return ticks - lostAt >= GIVE_UP ? "unreachable" : null;
        }
        lostAt = -1;
        Cell next = path.getFirst();
        controls = face(new Vec(next.x() + .5, next.y(), next.z() + .5), 1, next.y() > body.pose().y() + .6);
        return null;
    }

    private boolean near(Cell c) {
        Pose p = body.pose();
        return Math.hypot(c.x() + .5 - p.x(), c.z() + .5 - p.z()) < .35 && Math.abs(c.y() - p.y()) < .6;
    }

    private Controls face(Vec at, double forward, boolean jump) {
        Pose p = body.pose();
        double yaw = Math.toDegrees(Math.atan2(p.x() - at.x(), at.z() - p.z()));
        double turn = Math.IEEEremainder(yaw - p.yaw(), 360);
        return new Controls(Math.abs(turn) > TURN ? 0 : forward, turn, jump, forward > 0, false);
    }

    /** The shortest walk over standable cells, a step up or down at a time; empty when there is none. */
    private List<Cell> way(Cell from, Cell goal) {
        Map<Cell, Cell> came = new HashMap<>();
        var queue = new ArrayDeque<Cell>();
        came.put(from, from);
        queue.add(from);
        while (!queue.isEmpty()) {
            Cell at = queue.poll();
            if (at.distanceSquared(goal) <= 1) {
                List<Cell> out = new ArrayList<>();
                for (Cell c = at; !c.equals(from); c = came.get(c)) out.add(c);
                Collections.reverse(out);
                return out;
            }
            for (int[] d : WAYS) {
                Cell next = step(at, d);
                if (next == null || next.distanceSquared(from) > CHASE * CHASE || came.putIfAbsent(next, at) != null) continue;
                queue.add(next);
            }
        }
        return List.of();
    }

    private Cell step(Cell at, int[] way) {
        SimRules rules = body.sim().rules();
        SimWorld world = body.sim().world();
        for (int dy = 1; dy >= -1; dy--) {
            Cell next = at.offset(way[0], dy, way[1]);
            if (!rules.standable(world, next)) continue;
            Cell head = (dy == 1 ? at : next).offset(0, 2, 0);
            if (dy == 0 || rules.passable(world, head)) return next;
        }
        return null;
    }
}
