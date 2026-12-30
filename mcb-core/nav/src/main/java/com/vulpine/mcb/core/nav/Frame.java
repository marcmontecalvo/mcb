package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.FlightPlanner;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.Entity;
import java.util.List;

/** Everything read once at the start of a tick; nothing in it outlives the tick. */
final class Frame {
    /** Entities this far from the body are known to the walk (claim scan reaches 16 too). */
    static final double SENSE_RADIUS = 16;

    final long tick;
    final Pose pose;
    final Condition body;
    /** Raw facts: re-read on every call, so an edit seen mid-tick is seen at once. */
    final RouteGeometry.Reader facts;
    /** Caches what it reads: one decision's view of the world. */
    final RouteGeometry geometry;
    final List<Entity> entities;
    /** The running walk's. */
    final WalkRules rules;
    private final Env env;
    private Crowd crowd;
    private Abilities abilities;
    private FlightPlanner.Wings wings;

    Frame(Env env, WalkRules rules, long tick) {
        this.env = env;
        this.rules = rules;
        this.tick = tick;
        this.pose = env.ports.body().pose();
        this.body = env.ports.body().condition();
        // Powder snow is a floor under leather boots: the walk, the check of each step and the plan all see it so.
        // So is magma for a body that already stands on it, until it is off.
        this.facts = com.vulpine.mcb.body.HotFloor.of(com.vulpine.mcb.body.PowderSnowFloor.of(env.sight.facts(rules), body.frost().leatherBoots(), body.frost().inPowderSnow()),
            pose.x(), pose.y(), pose.z());
        env.facts = facts;
        this.geometry = new RouteGeometry(facts);
        this.entities = env.ports.entities().near(pose.x(), pose.y(), pose.z(), SENSE_RADIUS);
    }

    /** What the body can do now, from the live inventory; read when a plan or an order needs it. */
    Abilities abilities() {
        if (abilities == null) {
            abilities = Abilities.of(env.ports.terrain().blocks(), env.ports.body().inventory(), rules.reserved(),
                env.ports.terrain().waterBoils());
        }
        return abilities;
    }

    /** What the body may fly with: an elytra or rockets that are kept back for their owner stay in the bag. */
    FlightPlanner.Wings wings() {
        if (wings == null) {
            var all = env.ports.body().wings();
            boolean kept = rules.reserved().getOrDefault(ItemIds.ELYTRA, 0) > 0;
            wings = new FlightPlanner.Wings(kept ? 0 : all.uses(), Math.max(0, all.rockets() - rules.reserved().getOrDefault(ItemIds.ROCKET, 0)));
        }
        return wings;
    }

    /**
     * In the air: not on the ground, not in water, feet not in a climbable. No stance is the body's
     * own until it lands (a fractional y with nothing under it), so neither a plan nor a centring can
     * start from here. Water and climbables hold a body.
     */
    boolean airborne() {
        if (pose.onGround() || body.inWater()) return false;
        RouteMotor.Point feet = new RouteMotor.Point(Math.floor(pose.x()), Math.floor(pose.y()), Math.floor(pose.z()));
        return !geometry.climbable(feet);
    }

    /** Other bodies, people and claimed stands around the body; built when first needed. */
    Crowd crowd() {
        if (crowd == null) crowd = Crowd.of(entities, env.ports.claims(), env.bodyId, tick, pose.cell());
        return crowd;
    }
}
