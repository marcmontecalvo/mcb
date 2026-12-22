package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.FightOrder.Lift;
import java.util.List;
import java.util.Objects;

/**
 * What is around one fight that a smash needs and the weapons alone do not give: whether the body has room to be lifted,
 * its own health against a fall, and who stands where the blow's splash lands. The part that does not depend on the
 * target (launches, body, floor, footing) is built once per decision ({@link Scenes#base}); {@link #at} adds a target.
 *
 * @param launches the wind-charge launches the column above the body has room for, empty when it is not clear for any
 * @param body the body as a fall would find it: health, absorption, armor and effects
 * @param healthFloor health a miss may not take the body below
 * @param from where the body stands, and so launches from, or null when unknown
 * @param target where the target stands, or null when unknown
 * @param teammates where the body's teammates stand
 */
public record Scene(List<Launch> launches, FallDamage.Body body, double healthFloor, Point from, Point target, List<Point> teammates) {
    /** The mace's splash: a smash lands a shockwave this far out, and it hurts a teammate as it hurts a foe. */
    public static final double SPLASH = 3.5;
    /** No lift anywhere: no smash. */
    public static final Scene NONE = new Scene(List.of(), FallDamage.Body.HEALTHY, FallDamage.HEALTH_FLOOR, null, null, List.of());

    /**
     * A wind-charge launch with room to rise.
     *
     * @param lift how the body launches
     * @param peak the height the feet reach above where they left the ground
     */
    public record Launch(Lift lift, double peak) {
        public Launch {
            Objects.requireNonNull(lift, "lift");
            if (!(peak > 0)) throw new IllegalArgumentException("a launch rises: " + peak);
        }
    }

    public Scene {
        launches = List.copyOf(launches);
        teammates = List.copyOf(teammates);
        if (body == null) throw new IllegalArgumentException("a scene needs a body");
    }

    /** This scene around a target and the teammates near it. */
    public Scene at(Point newTarget, List<Point> mates) {
        return new Scene(launches, body, healthFloor, from, newTarget, mates);
    }

    /** Whether a teammate stands within the splash of the target. */
    public boolean crowded() {
        if (target == null) return false;
        for (Point mate : teammates) if (mate.dist(target) < SPLASH) return true;
        return false;
    }

    /** Blocks from the top of {@code launch} down to the target's footing. */
    public double fall(Launch launch) {
        return launch.peak() + (from == null || target == null ? 0 : from.y() - target.y());
    }

    /**
     * Blocks of a missed blow's fall that hurt: only what lies below the launch. The game takes back the rise of a wind
     * charge's own burst (LivingEntity.causeFallDamage counts no more than the drop below where the burst hit), so a miss
     * on level ground costs nothing, however high the launch.
     */
    public double drop() {
        return from == null || target == null ? 0 : Math.max(0, from.y() - target.y());
    }

    /**
     * Whether a miss of {@code launch} would leave the body at its floor or above. A dive or a Riptide falls the whole way
     * but the scene only offers it with a water bucket to pour under the body, so it always does; a wind launch gets the
     * rise back and only the drop below it hurts.
     */
    public boolean survivesMiss(Launch launch) {
        return !launch.lift().wind() || survivesMiss();
    }

    /** Whether a blow that missed would leave the body at its floor or above. */
    public boolean survivesMiss() {
        return body.hitPoints() - FallDamage.damage(drop(), null, body) >= healthFloor;
    }
}
