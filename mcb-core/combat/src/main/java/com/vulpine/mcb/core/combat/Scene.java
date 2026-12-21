package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.body.FallDamage;
import java.util.List;

/**
 * What is around one fight that a smash needs and the weapons alone do not give: whether the body has room to be lifted,
 * its own health against a fall, and who stands where the blow's splash lands. The part that does not depend on the
 * target (launch, body, floor) is built once per decision ({@link Scenes#base}); {@link #at} adds a target.
 *
 * @param launch the lift a wind charge gives from where the body stands, or null when the column above it is not clear
 * @param body the body as a fall would find it: health, absorption, armor and effects
 * @param healthFloor health a miss may not take the body below
 * @param target where the target stands, or null when unknown
 * @param teammates where the body's teammates stand
 */
public record Scene(Launch launch, FallDamage.Body body, double healthFloor, Point target, List<Point> teammates) {
    /** The mace's splash: a smash lands a shockwave this far out, and it hurts a teammate as it hurts a foe. */
    public static final double SPLASH = 3.5;
    /** No lift anywhere: no smash. */
    public static final Scene NONE = new Scene(null, FallDamage.Body.HEALTHY, FallDamage.HEALTH_FLOOR, null, List.of());

    /**
     * A wind-charge launch with room to rise.
     *
     * @param peak the height the feet reach above where they left the ground
     */
    public record Launch(double peak) {
        public Launch {
            if (!(peak > 0)) throw new IllegalArgumentException("a launch rises: " + peak);
        }
    }

    public Scene {
        teammates = List.copyOf(teammates);
        if (body == null) throw new IllegalArgumentException("a scene needs a body");
    }

    /** This scene around a target and the teammates near it. */
    public Scene at(Point newTarget, List<Point> mates) {
        return new Scene(launch, body, healthFloor, newTarget, mates);
    }

    /** Whether a teammate stands within the splash of the target. */
    public boolean crowded() {
        if (target == null) return false;
        for (Point mate : teammates) if (mate.dist(target) < SPLASH) return true;
        return false;
    }

    /** Whether a fall of {@code blocks} that missed would leave the body at its floor or above. */
    public boolean survives(double blocks) {
        return body.hitPoints() - FallDamage.damage(blocks, null, body) >= healthFloor;
    }
}
