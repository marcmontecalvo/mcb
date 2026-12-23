package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.body.FightSwim;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.WindLift;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.nav.NavFacts;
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
import java.util.Set;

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

    /**
     * A smash on a wind-charge launch: the walk to near the target, where the charge popped at the feet lifts the body as
     * high as the lift table says, and the fall onto the target; once it is over (or given up) the fight is plain melee with the finisher.
     */
    private enum Phase { CLOSE_IN, AIR, OVER }

    /** Ticks to get near the target; past it the smash is given up, loudly. */
    private static final int CLOSE_IN_WALK = 300;
    private static final WindLift LIFTS = WindLift.vanilla();
    /** In the air the body drifts toward the target until it is this near (blocks, level). */
    private static final double OVER_IT = .8;
    /** Gravity and drag a tick: the next tick's fall, to strike on the last one before landing. */
    private static final double GRAVITY = .08, DRAG = .98;

    private final SimBody body;
    private final FightOrder order;
    private final SimCreature target;
    private final double fallStart;
    private Phase phase = Phase.OVER;
    private String weapon, smashGivenUp = "";
    private int ticks, charged, hits, smashes, phaseTicks;
    private double dealt, smashDamage, launchedFrom, closest = FightReport.NONE;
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
        fallStart = body.physics().fallTaken();
        if (order.tactic().style() == FightOrder.Style.SMASH) {
            if (body.items().count(SimWeapons.MACE) == 0) smashGivenUp = "no_mace";
            else if (body.items().count(SimWeapons.WIND_CHARGE) == 0) smashGivenUp = "no_charge";
            else phase = Phase.CLOSE_IN;
        }
        pathTick = -REPLAN;
        hold();
    }

    /**
     * Holds the ordered weapon while carried (the mace through a smash, the melee weapon after it), else the best one; a
     * change makes the next blow charge afresh.
     */
    private void hold() {
        String wanted = order.weapon();
        String melee = order.tactic().melee();
        if (order.tactic().style() == FightOrder.Style.SMASH && phase == Phase.OVER && melee != null && body.items().count(melee) > 0) {
            wanted = melee;
        }
        String best = wanted != null && body.items().count(wanted) > 0 ? wanted : SimWeapons.best(body.items());
        if (Objects.equals(best, weapon)) return;
        weapon = best;
        charged = 0;
        body.hold(best);
    }

    /** What the fight counted so far. Crits are not simulated, and no arrows fly. */
    FightReport report() {
        var details = new FightReport.Details(null, "", 0, 0, 0, Map.of(), Map.of(), null, Map.of(), List.of(),
            smashes, Math.round(smashDamage * 10) / 10.0, Math.round((body.physics().fallTaken() - fallStart) * 10) / 10.0, smashGivenUp, List.of());
        return new FightReport(killed ? 1 : 0, killed, where, hits, 0, Math.round(dealt * 10) / 10.0, 0, ticks, closest, "", details);
    }

    /** What the body holds this tick. */
    Controls controls() { return controls; }

    /** Null while it runs, "done", or why it ended. In water over its head the body treads water all the while, as the live one does. */
    String tick() {
        String end = act();
        if (body.physics().inWater() && FightSwim.floats(geometry(), swimmer())) controls = controls.withJump(true);
        return end;
    }

    private String act() {
        ticks++;
        charged++;
        controls = Controls.STOP;
        if (body.vitals().health() <= order.floor()) return "low_health";
        if (ticks > order.maxTicks()) return "timeout";
        if (target == null || target.health() <= 0) return "done";
        Pose pose = body.pose();
        double distance = new Vec(pose.x(), pose.y(), pose.z()).distance(target.at());
        if (closest == FightReport.NONE || distance < closest) closest = distance;
        // on its own launch the body looks from the ground it left: the rise is the attack, not a retreat
        double away = phase == Phase.AIR ? new Vec(pose.x(), launchedFrom, pose.z()).distance(target.at()) : distance;
        if (away > order.radius()) return "done";
        hold();
        if (phase != Phase.OVER && smash()) return killed ? "done" : null;
        if (BodyOps.touches(body, target) != null) return approach(target.feet(), false, distance);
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

    /**
     * One tick of a wind-charge smash: the walk to near the target, the charge popped at the feet there, and the blow on
     * the last tick of the fall before landing. False once the smash is over or given up, so the same tick carries on as
     * melee.
     */
    private boolean smash() {
        phaseTicks++;
        var legs = body.physics();
        Vec at = target.at();
        double gap = Math.hypot(at.x() - legs.x(), at.z() - legs.z());
        if (phase == Phase.CLOSE_IN) {
            if (!order.tactic().lift().wind()) return giveUp("lift_unsupported");  // the sim models no elytra or Riptide flight
            if (gap <= FightOrder.LAUNCH_GAP && legs.onGround()) {
                body.items().remove(SimWeapons.WIND_CHARGE, 1);
                launchedFrom = legs.y();
                legs.launch(LIFTS.peak(order.tactic().lift()));
                charged = 0;  // back from the charge to the mace: its swing starts afresh
                phase = Phase.AIR;
                path = List.of();
                controls = face(at, 0, false);
                return true;
            }
            if (phaseTicks > CLOSE_IN_WALK) return giveUp("launch_late");
            String why = approach(target.feet(), false, gap);
            return why == null || giveUp("no_route");
        }
        boolean air = !legs.onGround();
        if (!air) {  // down again without a blow: the target moved off, the fight goes on as melee
            smashGivenUp = "missed";
            phase = Phase.OVER;
            return false;
        }
        double fall = legs.fallDistance();
        if (air && fall > SimWeapons.SMASH_MIN_FALL && BodyOps.touches(body, target) == null && landsNext(legs)) {
            strike(SimWeapons.smashBonus(fall));
            smashes++;
            legs.forgiveFall();
            phase = Phase.OVER;
            return true;
        }
        controls = face(at, gap > OVER_IT ? 1 : 0, false);  // in the air it drifts over the target and brakes there
        return true;
    }

    /** Whether the next tick of the fall reaches the target's own footing: the last chance for a blow in the air. */
    private boolean landsNext(com.vulpine.mcb.core.sim.physics.PlayerPhysics legs) {
        double next = (legs.vy() - GRAVITY) * DRAG;
        return legs.y() + next <= target.at().y();
    }

    /** The smash is called off, and the reason kept for the report; the fight goes on as melee. Always false. */
    private boolean giveUp(String why) {
        phase = Phase.OVER;
        smashGivenUp = why;
        path = List.of();
        pathTick = -REPLAN;
        lostAt = -1;
        return false;
    }

    private void strike() {
        strike(0);
    }

    private void strike(double bonus) {
        double damage = SimWeapons.damage(weapon, charged) + bonus;
        if (bonus > 0) smashDamage += damage;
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
    private String approach(Cell goal, boolean exact, double distance) {
        if (swims(target.at())) {
            lostAt = -1;
            pathTick = -REPLAN;
            controls = face(target.at(), 1, true);
            return null;
        }
        if (ticks - pathTick >= REPLAN) {
            path = new ArrayList<>(way(body.feet(), goal, exact));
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

    /** Whether it floats and may swim one cell on toward there (FightSwim). */
    private boolean swims(Vec at) {
        if (!body.physics().inWater()) return false;
        Pose p = body.pose();
        double dx = at.x() - p.x(), dz = at.z() - p.z();
        boolean alongX = Math.abs(dx) >= Math.abs(dz);
        return FightSwim.next(geometry(), swimmer(), alongX ? (int) Math.signum(dx) : 0, alongX ? 0 : (int) Math.signum(dz)) != null;
    }

    private RouteGeometry geometry() {
        return new RouteGeometry(NavFacts.reader(body.sim().terrain(), Set.of()));
    }

    private RouteMotor.Pose swimmer() {
        var p = body.physics();
        return new RouteMotor.Pose(p.x(), p.y(), p.z(), p.vx(), p.vz(), p.yaw(), p.onGround(), body.vitals().food(), p.inWater());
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

    /**
     * The shortest walk over standable cells, a step up or down at a time, to beside the goal (to the goal itself when
     * {@code exact}); empty when there is none.
     */
    private List<Cell> way(Cell from, Cell goal, boolean exact) {
        Map<Cell, Cell> came = new HashMap<>();
        var queue = new ArrayDeque<Cell>();
        came.put(from, from);
        queue.add(from);
        while (!queue.isEmpty()) {
            Cell at = queue.poll();
            if (exact ? at.equals(goal) : at.distanceSquared(goal) <= 1) {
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
