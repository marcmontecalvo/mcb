package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.body.Pose;
import java.util.List;

/** Everything read once at the start of a tick; nothing in it outlives the tick. */
final class Frame {
    /** Entities this far from the body are known to the walk (claim scan reaches 16 too). */
    static final double SENSE_RADIUS = 16;

    final long tick;
    final Pose pose;
    final Vitals vitals;
    /** Raw facts: re-read on every call, so an edit seen mid-tick is seen at once. */
    final RouteGeometry.Reader facts;
    /** Caches what it reads: one decision's view of the world. */
    final RouteGeometry geometry;
    final List<Entity> entities;
    private final Env env;
    private Crowd crowd;
    private Abilities abilities;

    Frame(Env env, long tick) {
        this.env = env;
        this.tick = tick;
        this.pose = env.ports.body().pose();
        this.vitals = env.ports.body().vitals();
        this.facts = env.sight.facts(env.policy.keepShut());
        env.facts = facts;
        this.geometry = new RouteGeometry(facts);
        this.entities = env.ports.entities().near(pose.x(), pose.y(), pose.z(), SENSE_RADIUS);
    }

    /** What the body can do now, from the live inventory; read when a plan or an order needs it. */
    Abilities abilities() {
        if (abilities == null) {
            abilities = Abilities.of(env.ports.terrain().blocks(), env.ports.body().inventory(), env.policy.reserved());
        }
        return abilities;
    }

    /** Other bodies, people and claimed stands around the body; built when first needed (the claim scan is not free). */
    Crowd crowd() {
        if (crowd == null) crowd = Crowd.of(entities, env.ports.claims(), env.bodyId, tick, pose.cell());
        return crowd;
    }
}
