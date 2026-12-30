package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.consume.Hunger;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.Urgency;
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
        /** The stop it eats in; null while it does not. */
        StopTicket stop;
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
            s.stop = null;
        }
        if (s.stop != null) {
            if (!s.stop.state().terminal()) return true;
            s.stop = null;
            return false;
        }
        if (hub.feeds(body.id())) return false;
        String food = s.hunger.due(tick);
        if (food == null) return false;
        if (hub.jobOf(body.id()).isEmpty() && body.busy()) return false;
        s.stop = hub.agendas().attach(body).post(StopRequest.of("eat", "guard", "guard", Urgency.NOW, (eater, now) -> meal(s.hunger, eater, food, now)));
        return true;
    }

    private static Turn meal(Hunger hunger, Body body, String food, long now) {
        hunger.attempt(food, now);
        Action meal = body.eat(food);
        return new Turn(now) {
            @Override
            boolean goesOn(long tick) {
                if (!meal.status().terminal()) return true;
                if (meal.status() == Action.Status.DONE) hunger.ate();
                return false;
            }

            @Override
            void dropped(String why) {
                if (!gone(why) && !meal.status().terminal()) body.cancel();
            }
        };
    }

    /** The operator's stop: the meal is dropped and the body is its job's again. */
    void drop(String bodyId) {
        State s = states.get(bodyId);
        if (s != null && s.stop != null) s.stop.cancel();
    }

    void gone(String bodyId) {
        drop(bodyId);
        states.remove(bodyId);
    }
}
