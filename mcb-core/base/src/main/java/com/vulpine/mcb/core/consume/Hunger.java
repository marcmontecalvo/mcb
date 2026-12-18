package com.vulpine.mcb.core.consume;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.item.ItemFacts;
import java.util.Comparator;

/**
 * When one body eats, looks for food or rests, shared by every job that keeps a body at work for long.
 * Food that cannot be had is given up, never waited for.
 */
public final class Hunger {
    /** At or below this a body does not start a hunt. */
    public static final int WEAK_HEALTH = 6;
    public static final int FOOD_POINTS = 16;
    /** How many kinds of food are thought of. */
    public static final int FOODS = 6;
    /** At or below this a body that holds food eats it. */
    public static final int EAT_AT = 14;
    /** At or below this a body with no food goes looking for some. */
    public static final int STARVING = 10;
    private static final int HEALED = 10;
    /** A body this full heals by itself. */
    private static final int HEALS_AT = 18;
    /** Slower than any natural healing: a body that did not gain in this time is not healing. */
    private static final long HEAL_TICKS = 200;
    /** A meal that failed, or food that was not found, is tried again no sooner than this. */
    public static final long RETRY_TICKS = 200;

    public enum Fitness { FIT, EAT, HEALING, WEAK }

    private final Body body;
    private final ItemFacts items;
    private String attempted;
    private long attemptEnds;
    private boolean gaveUp;
    private boolean healing;
    private double bestHealth;
    private long healedAt;

    public Hunger(Body body, ItemFacts items) {
        this.body = body;
        this.items = items;
    }

    /** The most nutritious food held; null when there is none. */
    public String held() {
        return body.inventory().counts().keySet().stream().filter(items::isFood)
            .max(Comparator.comparingInt(items::nutrition)).orElse(null);
    }

    /** The food to eat now, or null: a hungry body eats, and a hurt one eats until it is full enough to heal. */
    public String due(long tick) {
        var vitals = body.vitals();
        boolean hungry = vitals.food() <= EAT_AT;
        boolean hurt = vitals.health() < vitals.maxHealth() - 1e-3 && vitals.food() < HEALS_AT;
        if (!hungry && !hurt) return null;
        String food = held();
        return food != null && !tried(food, tick) ? food : null;
    }

    /** A food that could not be eaten is tried again a little later, not every tick. */
    private boolean tried(String food, long tick) { return food.equals(attempted) && tick < attemptEnds; }

    /** A meal of {@code food} begins: it is not begun again for a while unless it {@link #ate}. */
    public void attempt(String food, long now) {
        attempted = food;
        attemptEnds = now + RETRY_TICKS;
    }

    /** The meal was eaten. */
    public void ate() {
        attempted = null;
        gaveUp = false;
    }

    public boolean needsFood() { return !gaveUp && body.vitals().food() <= STARVING && held() == null; }

    public void giveUp() { gaveUp = true; }

    /** Whether the body may fight now, and what it should do about it if not. */
    public Fitness fitness(long tick) {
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
