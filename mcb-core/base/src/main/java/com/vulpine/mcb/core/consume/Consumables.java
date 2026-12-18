package com.vulpine.mcb.core.consume;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.Task;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Keeps one body fed while it works: it eats what it carries when hungry; with none, it asks each {@link FoodSource}
 * in turn. Food it cannot get is not waited for: the first miss lets the work go on and asks again later, the second
 * ends in {@code no_food}, which the job names as its reason.
 */
public final class Consumables {
    public enum State { FREE, BUSY, FAILED }

    public static final String NO_FOOD = "no_food";
    private static final int MISSES = 2;

    private final Body body;
    private final Hunger hunger;
    private final List<FoodSource> sources;
    private Task current;
    private boolean eating;
    private int misses;
    private long askAt;
    private boolean failed;

    public Consumables(Body body, ItemFacts items, List<FoodSource> sources) {
        this.body = body;
        this.hunger = new Hunger(body, items);
        this.sources = List.copyOf(sources);
    }

    /** A task that is already DONE: a source with nothing to travel for. */
    public static Task done() {
        return new Task() {
            @Override public Status tick(long tick) { return Status.DONE; }
            @Override public String reason() { return ""; }
            @Override public void cancel() { }
        };
    }

    public State tick(long tick) { return tick(tick, () -> true); }

    /**
     * One tick. With {@code mayAsk} false (a chest is yet to be looked into) a body without food is not sent for any
     * and no miss is counted: the answer is not in yet.
     */
    public State tick(long tick, BooleanSupplier mayAsk) {
        if (failed) return State.FAILED;
        if (current != null) {
            Task.Status s = current.tick(tick);
            if (s == Task.Status.RUNNING) return State.BUSY;
            boolean meal = eating;
            String why = current.reason();
            current = null;
            eating = false;
            if (meal) {
                if (s == Task.Status.DONE) {
                    hunger.ate();
                    misses = 0;
                }
                return State.FREE;
            }
            // The trip brought none home: a miss, unless someone's urgent stop took a body off it (A2: not a refusal).
            if (hunger.held() == null && !preempted(why) && miss(tick)) return State.FAILED;
            if (hunger.held() != null) misses = 0;
        }
        String food = hunger.due(tick);
        if (food != null) {
            hunger.attempt(food, tick);
            current = new Meal(body, food);
            eating = true;
            return State.BUSY;
        }
        if (!hunger.needsFood() || tick < askAt || !mayAsk.getAsBoolean()) return State.FREE;
        for (FoodSource source : sources) {
            Task trip = source.bring(body, tick);
            if (trip == null) continue;
            current = trip;
            askAt = tick + Hunger.RETRY_TICKS;
            return State.BUSY;
        }
        return miss(tick) ? State.FAILED : State.FREE;
    }

    /** A trip ended because a stop preempted this body or the teammate's: not the food's fault, so not counted. */
    static boolean preempted(String reason) {
        return reason != null && (reason.startsWith("preempted:") || reason.startsWith("partner:preempted:"));
    }

    /** Counts one miss; true once it is the last. */
    private boolean miss(long tick) {
        askAt = tick + Hunger.RETRY_TICKS;
        if (++misses >= MISSES) failed = true;
        return failed;
    }

    /** "" while all is well; {@link #NO_FOOD} once it has ended. */
    public String reason() { return failed ? NO_FOOD : ""; }

    /** A meal or a trip for food is under way. */
    public boolean active() { return current != null; }

    /** Stops what is under way at once. */
    public void cancel() {
        if (current != null) current.cancel();
        current = null;
        eating = false;
    }

    /** As {@link #cancel()}, with the reason the trip ends under (a stop took the body: {@code preempted:<kind>}). */
    public void cancel(String why) {
        if (current != null) current.cancel(why);
        current = null;
        eating = false;
    }
}
