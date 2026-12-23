package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.consume.Hunger;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.JobHub;
import java.util.HashMap;
import java.util.Map;

/**
 * What a body eats with no foe near ({@link Hunger#due}): when hungry, and when hurt with a food bar too low to heal. For
 * an idle body and for a job that does not feed its bodies ({@link com.vulpine.mcb.core.job.Job#feeds}), which waits
 * the second and a half a meal takes.
 */
final class Meals {
    private static final class State {
        Body body;
        Hunger hunger;
        Action meal;
    }

    private final JobHub hub;
    private final ItemFacts facts;
    private final Map<String, State> states = new HashMap<>();

    Meals(JobHub hub, ItemFacts facts) {
        this.hub = hub;
        this.facts = facts;
    }

    /** True while the body eats: nothing else is asked of it this tick. */
    boolean tick(Body body, long tick) {
        State s = states.computeIfAbsent(body.id(), id -> new State());
        if (s.body != body) {
            s.body = body;
            s.hunger = new Hunger(body, facts);
            s.meal = null;
        }
        if (s.meal != null) {
            if (!s.meal.status().terminal()) return true;
            if (s.meal.status() == Action.Status.DONE) s.hunger.ate();
            s.meal = null;
            hub.resume(body.id());
            return false;
        }
        if (hub.feeds(body.id())) return false;
        String food = s.hunger.due(tick);
        if (food == null) return false;
        if (hub.jobOf(body.id()).isPresent()) {
            if (!hub.suspend(body.id(), "eating")) return false;
        } else {
            if (body.busy()) return false;
            hub.guardHolds(body.id());
        }
        s.hunger.attempt(food, tick);
        s.meal = body.eat(food);
        return true;
    }

    /** The meal is dropped: a threat, a stop. The body is its job's again. */
    void drop(String bodyId) {
        State s = states.get(bodyId);
        if (s == null || s.meal == null) return;
        if (!s.meal.status().terminal()) s.body.cancel();
        s.meal = null;
        hub.resume(bodyId);
    }

    void gone(String bodyId) {
        states.remove(bodyId);
    }
}