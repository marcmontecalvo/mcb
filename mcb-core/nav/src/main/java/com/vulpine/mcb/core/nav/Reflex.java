package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.GlideMotor;
import com.vulpine.mcb.body.LeapMotor;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.RouteReflex;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightReport;
import com.vulpine.mcb.core.body.Hostiles;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What a walking body does about a hostile that closes in, as a player would: a healthy body hits it back with its
 * own fight action; a hurt one, or one facing what nobody trades blows with, backs off through the same route motor
 * as any walk (the motor knows nothing about threats). Either pre-empts whatever the walk was doing; when it ends the
 * walk plans again from where the body stands, and the next tick decides again.
 */
final class Reflex {
    /** Close hostiles the body backs away from rather than fights hand to hand. */
    static final Set<String> BACK_OFF = Set.of("minecraft:creeper", "minecraft:warden", "minecraft:ravager",
        "minecraft:guardian", "minecraft:elder_guardian");
    /** How far round the body a fight looks for what to hit. */
    static final int FIGHT_RADIUS = 6;
    private static final String UNREACHABLE = "unreachable";
    /** How a fight may end and leave the walk to go on: won, broken off near a creeper or warden, too hurt, out of time, no way to the mob. */
    private static final Set<String> FIGHT_ENDS = Set.of("avoid", "low_health", "timeout", UNREACHABLE);
    /** Fights in a row that run out of time before the walk gives up as under attack. */
    static final int FIGHT_TIMEOUTS = 2;

    /** A mob the fight found no way to hit is left be for this long (5 s). */
    static final int UNMET_TICKS = 100;

    /** Where a mob's eyes are, as a share of its height. */
    private static final double MOB_EYE = 0.85;

    private final Env env;

    Reflex(Env env) {
        this.env = env;
    }

    /** Fights or backs off when a hostile is within range of a standing body; true when one started or the walk ended on a refusal. */
    boolean check(Walk w, Frame f) {
        if (w.phase == Walk.Phase.REFLEX || w.phase == Walk.Phase.FIGHT) return false;
        // A leap that has begun is landed first; the mob is looked at on the ground.
        if (w.kind == Walk.Kind.LEAP && LeapMotor.COMMITTED.equals(env.ports.motor().status().detail())) return false;
        if (w.kind == Walk.Kind.FLIGHT && GlideMotor.COMMITTED.equals(env.ports.motor().status().detail())) return false;
        List<Map<String, Object>> threats = new ArrayList<>();
        double health = f.body.vitals().health();
        w.unmet.values().removeIf(u -> u.until() <= f.tick || health < u.health());
        Entity nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        boolean backOff = false;
        for (Entity e : f.entities) {
            if (!Hostiles.isHostile(e.type())) continue;
            double d = Math.sqrt(Math.pow(e.x() - f.pose.x(), 2) + Math.pow(e.y() - f.pose.y(), 2) + Math.pow(e.z() - f.pose.z(), 2));
            if (!RouteReflex.close(e.type(), d) || w.unmet.containsKey(e.uuid()) || !sees(f, e)) continue;
            threats.add(Map.of("type", e.type(), "position", List.of(e.x(), e.y(), e.z())));
            backOff |= BACK_OFF.contains(e.type());
            if (d < nearestDistance) {
                nearest = e;
                nearestDistance = d;
            }
        }
        if (nearest == null || !f.pose.onGround()) return false;
        if (!backOff && health > FightOrder.DEFAULT_FLOOR) return fight(w, nearest, nearestDistance, health);
        return retreat(w, f, threats);
    }

    /** A mob behind a wall neither gets at the body nor blows up at it: a walk that backed away from one never got past. */
    private boolean sees(Frame f, Entity e) {
        return env.sight.sees(ReachCheck.eye(f.pose), new Vec(e.x(), e.y() + e.height() * MOB_EYE, e.z()));
    }

    private boolean fight(Walk w, Entity nearest, double distance, double health) {
        if (w.kind != Walk.Kind.NONE) w.halt(env.ports.motor(), "threat_reflex");
        w.idle();
        w.planner = null;
        w.fight = env.ports.defense().fight(new FightOrder(null, null, FightOrder.Tactic.MELEE, FIGHT_RADIUS,
            FightOrder.DEFAULT_FLOOR, FightOrder.DEFAULT_MAX_TICKS));
        w.fightWith = nearest.uuid();
        w.phase = Walk.Phase.FIGHT;
        env.emit("reflex_fight", "type", nearest.type(), "distance", distance, "health", health);
        return true;
    }

    private boolean retreat(Walk w, Frame f, List<Map<String, Object>> threats) {
        List<RouteMotor.Point> points = RouteReflex.retreat(motorPose(f), threats, f.geometry);
        if (points.isEmpty()) return false;
        if (w.kind != Walk.Kind.NONE) w.halt(env.ports.motor(), "threat_reflex");
        w.idle();
        w.planner = null;
        List<Spot> route = points.stream().map(p -> new Spot((int) Math.floor(p.x()), p.y(), (int) Math.floor(p.z()))).toList();
        RouteOrder order = Orders.route(env.id("route"), route, w.rules, f.body);
        String refusal = env.ports.motor().startRoute(order);
        if (!refusal.isEmpty()) {
            w.refused(refusal);
            return true;
        }
        w.order(Walk.Kind.RETREAT, order.id());
        w.phase = Walk.Phase.REFLEX;
        env.emit("reflex_retreat", "route_id", order.id(), "points", route.size());
        return true;
    }

    /** The retreat runs in the motor; when it ends (any way), plan again. */
    void tick(Walk w) {
        MotorStatus s = env.ports.motor().status();
        if (!s.id().equals(w.orderId)) {
            w.refused("motor_lost_order");
            return;
        }
        if (s.state() == MotorStatus.State.FOLLOWING) return;
        env.routeFinished(w.orderId, s);
        w.replan();
    }

    /**
     * The fight runs in the body; when it ends the walk plans again and the next tick looks again. A fight the body
     * refused or lost for any other reason is a fault; one that hit nothing, for want of a way to the mob or a sight of it,
     * leaves that mob be for a while; fights that keep running out of time mean the body cannot get
     * clear.
     */
    void fightTick(Walk w, Frame f) {
        Action a = w.fight;
        if (a.status() == Action.Status.RUNNING) return;
        w.fight = null;
        int kills = a.fight().map(FightReport::kills).orElse(0);
        env.emit("reflex_fight_finished", "status", a.status().name().toLowerCase(Locale.ROOT), "reason", a.reason(),
            "kills", kills, "detail", a.detail());
        if (a.status() == Action.Status.FAILED && !FIGHT_ENDS.contains(a.reason())) {
            w.refused("fight_" + a.reason());
            return;
        }
        boolean hitNothing = a.status() == Action.Status.DONE && kills == 0 && a.fight().map(FightReport::hits).orElse(0) == 0;
        if (hitNothing || UNREACHABLE.equals(a.reason())) {
            w.unmet.put(w.fightWith, new Walk.Unmet(f.tick + UNMET_TICKS, f.body.vitals().health()));
        }
        w.fightsTimedOut = a.reason().equals("timeout") ? w.fightsTimedOut + 1 : 0;
        if (w.fightsTimedOut >= FIGHT_TIMEOUTS) {
            w.motorReason = FIGHT_TIMEOUTS + " fights in a row ended timeout";
            w.fail(GoToAction.UNDER_ATTACK);
            return;
        }
        w.replan();
    }

    /** Breaks off the walk's fight when the walk ends while it runs. */
    void stop(Walk w, String reason) {
        if (w.fight != null && w.fight.status() == Action.Status.RUNNING) env.ports.defense().stop(reason);
        w.fight = null;
    }

    private static RouteMotor.Pose motorPose(Frame f) {
        Pose p = f.pose;
        return new RouteMotor.Pose(p.x(), p.y(), p.z(), f.body.vx(), f.body.vz(), p.yaw(), p.onGround(),
            f.body.food(), f.body.inWater());
    }
}
