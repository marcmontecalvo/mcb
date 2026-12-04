package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.consume.Hunger;

/** One meal as gather work: the body eats {@code food} and keeps its seat on the deposit while it does. */
final class Eat extends WorkTask {
    private final Hunger hunger;
    private final String food;

    Eat(GatherOps ops, Hunger hunger, String food, long now) {
        super(ops);
        this.hunger = hunger;
        this.food = food;
        hunger.attempt(food, now);
    }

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
        hunger.ate();
        done();
    }
}
