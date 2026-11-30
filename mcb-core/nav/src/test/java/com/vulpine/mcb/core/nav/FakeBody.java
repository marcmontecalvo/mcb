package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;

/** A body whose pose, vitals and inventory the test sets. */
final class FakeBody implements BodySense {
    private Pose pose;
    private Vitals vitals = Vitals.STILL;
    private Inventory inventory = Inventory.empty(36);

    FakeBody(double x, double y, double z) {
        pose = new Pose(x, y, z, 0f, 0f, true);
    }

    @Override public Pose pose() { return pose; }

    @Override public Vitals vitals() { return vitals; }

    @Override public Inventory inventory() { return inventory; }

    FakeBody at(double x, double y, double z) {
        pose = new Pose(x, y, z, pose.yaw(), pose.pitch(), pose.onGround());
        return this;
    }

    FakeBody onGround(boolean ground) {
        pose = new Pose(pose.x(), pose.y(), pose.z(), pose.yaw(), pose.pitch(), ground);
        return this;
    }

    FakeBody vitals(Vitals v) {
        vitals = v;
        return this;
    }

    FakeBody inventory(Inventory i) {
        inventory = i;
        return this;
    }
}
