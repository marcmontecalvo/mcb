package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.Task;
import java.util.Comparator;

/** When one body eats, looks for food or rests. Food that cannot be had is given up, never waited for. */
final class Hunger {
    /** At or below this a body does not start a hunt. */
    static final int WEAK_HEALTH = 6;
    static final int FOOD_POINTS = 16;
    /** How many kinds of food are thought of. */
    static final int FOODS = 6;
    private static final int HEALED = 10;
    /** A body this full heals by itself. */
    private static final int HEALS_AT = 18;
    /** Slower than any natural healing: a body that did not gain in this time is not healing. */
    private static final long HEAL_TICKS = 200;
    private static final long RETRY_TICKS = 200;

    enum Fitness { FIT, EAT, HEALING, WEAK }

    private final Body body;
    private final ItemFacts items;
    private String attempted;
    private long attemptEnds;
    private boolean gaveUp;
    private boolean healing;
    private double bestHealth;
    private long healedAt;

    Hunger(Body body, ItemFacts items) {
        this.body = body;
        this.items = items;
    }

    /** The most nutritious food held; null when there is none. */
    String held() {
        return body.inventory().counts().keySet().stream().filter(items::isFood)
            .max(Comparator.comparingInt(items::nutrition)).orElse(null);
    }

    /** The food to eat now, or null. */
    String due(long tick) {
        String food = held();
        return body.vitals().food() <= 14 && food != null && !tried(food, tick) ? food : null;
    }

    /** A food that could not be eaten is tried again a little later, not every tick. */
    private boolean tried(String food, long tick) { return food.equals(attempted) && tick < attemptEnds; }

    Task eat(GatherOps ops, String food, long now) {
        attempted = food;
        attemptEnds = now + RETRY_TICKS;
        return new WorkTask(ops) {
            @Override boolean keepsSeat() { return true; }

            @Override void advance(long tick) {
                if (!ops.active()) {
                    ops.start(tick, "eat", null, () -> ops.body.eat(food));
                    return;
                }
                var result = ops.poll(tick);
                if (result == null) return;
                if (!result.ok()) {
                    fail(result.reason());
                    return;
                }
                attempted = null;
                gaveUp = false;
                done();
            }
        };
    }

    boolean needsFood() { return !gaveUp && body.vitals().food() <= 10 && held() == null; }
    void giveUp() { gaveUp = true; }

    /** Whether the body may fight now, and what it should do about it if not. */
    Fitness fitness(long tick) {
        var vitals = body.vitals();
        if (vitals.health() > WEAK_HEALTH && !healing || vitals.health() >= HEALED) {
            healing = false;
            return Fitness.FIT;
        }
        if (!healing || vitals.health() > bestHealth) {
            healing = true;
            bestHealth = vitals.health();
            healedAt = tick;
        }
        String food = held();
        if (vitals.food() < HEALS_AT && food != null && !tried(food, tick)) return Fitness.EAT;
        if (vitals.food() >= HEALS_AT && tick - healedAt <= HEAL_TICKS) return Fitness.HEALING;
        return Fitness.WEAK;
    }
}
