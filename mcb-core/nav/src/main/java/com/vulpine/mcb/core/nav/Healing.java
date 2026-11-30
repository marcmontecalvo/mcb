package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Vitals;

/**
 * The wait for health. A plan that found no way only because a drop would leave the body under
 * the health floor is not a failed walk: the way exists, the body is just too hurt for it today.
 * The walk waits until the hit points the refused drop needed are back, eating when it can,
 * then plans again.
 */
final class Healing {
    /** Vanilla natural regeneration needs food of at least 18 (and eating is refused at the full 20). */
    static final int REGEN_FOOD = 18;
    private static final long REPORT_EVERY = 100;
    static final String TOO_HURT = "too_hurt_to_drop";
    static final String TOO_DEEP = "drop_too_deep";

    private final Env env;

    Healing(Env env) {
        this.env = env;
    }

    /** The planner refused a drop for {@code shortfall} hit points: wait for them, unless they can never come back. */
    void begin(Walk w, Frame f, double shortfall) {
        w.healNeeded = f.body.fall().hitPoints() + shortfall;
        w.eating = null;
        w.healEmitAt = f.tick;
        // Natural healing stops at full health (plus the absorption already held): a drop that needs more is a
        // fact about the world and this body, not something to wait for.
        if (w.healNeeded > f.body.vitals().maxHealth() + f.body.fall().absorption()) {
            w.motorReason = TOO_DEEP;
            SpotChoice.failed(env, w, f, GoToAction.UNREACHABLE);
            return;
        }
        w.go(Walk.Phase.HEAL);
    }

    void tick(Walk w, Frame f) {
        double hp = f.body.fall().hitPoints();
        if (hp >= w.healNeeded) {
            w.eating = null;
            w.replan();
            return;
        }
        boolean eating = w.eating != null && w.eating.status() == Action.Status.RUNNING;
        if (!eating) {
            w.eating = null;
            if (f.body.food() < Vitals.MAX_FOOD &&env.ports.meals().hasFood()) w.eating = env.ports.meals().eat();
        }
        // Hungry with nothing to eat: health will not come back, so waiting would never end.
        if (w.eating == null && f.body.food() < REGEN_FOOD) {
            w.motorReason = TOO_HURT;
            SpotChoice.failed(env, w, f, GoToAction.UNREACHABLE);
            return;
        }
        if (f.tick >= w.healEmitAt) {
            env.emit("walk_healing", "health", hp, "needed", w.healNeeded, "food", f.body.food(),"eating", w.eating != null);
            w.healEmitAt = f.tick + REPORT_EVERY;
        }
    }
}
