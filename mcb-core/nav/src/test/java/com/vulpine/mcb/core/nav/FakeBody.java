package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.Vitals;

/** A body whose pose, condition and inventory the test sets. */
final class FakeBody implements BodySense {
    /** In water with the head out, and with it under. */
    static final Condition WET = new Condition(0, 0, true, false, 300, 300, Vitals.FULL, FallDamage.Body.HEALTHY);
    static final Condition UNDER = new Condition(0, 0, true, true, 100, 300, Vitals.FULL, FallDamage.Body.HEALTHY);

    private Pose pose;
    private Condition condition = Condition.STILL;
    private com.vulpine.mcb.body.FlightPlanner.Wings wings = com.vulpine.mcb.body.FlightPlanner.Wings.NONE;
    private Inventory inventory = Inventory.empty(36);

    FakeBody(double x, double y, double z) {
        pose = new Pose(x, y, z, 0f, 0f, true);
    }

    /** Another health and food, every other fact kept (the fall and breath profiles carry matching values). */
    static Condition with(Condition c, double health, int food) {
        Vitals v = c.vitals();
        Vitals next = new Vitals(health, v.maxHealth(), food, v.saturation(), v.effects());
        return new Condition(c.vx(), c.vz(), c.inWater(), c.eyeInWater(), c.air(), c.maxAir(),
            next, c.fall().withHealth(health),
            com.vulpine.mcb.body.Breath.Body.from(c.air(), c.maxAir(), c.breath().oxygenBonus(), next));
    }

    @Override public Pose pose() { return pose; }

    @Override public Condition condition() { return condition; }

    @Override public Inventory inventory() { return inventory; }

    @Override public com.vulpine.mcb.body.FlightPlanner.Wings wings() { return wings; }

    FakeBody wings(int uses, int rockets) {
        wings = new com.vulpine.mcb.body.FlightPlanner.Wings(uses, rockets);
        return this;
    }

    FakeBody at(double x, double y, double z) {
        pose = new Pose(x, y, z, pose.yaw(), pose.pitch(), pose.onGround());
        return this;
    }

    FakeBody onGround(boolean ground) {
        pose = new Pose(pose.x(), pose.y(), pose.z(), pose.yaw(), pose.pitch(), ground);
        return this;
    }

    FakeBody condition(Condition c) {
        condition = c;
        return this;
    }

    FakeBody inventory(Inventory i) {
        inventory = i;
        return this;
    }
}
