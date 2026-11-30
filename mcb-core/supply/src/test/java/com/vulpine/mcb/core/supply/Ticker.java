package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.job.Task;
import java.util.function.LongConsumer;

/**
 * Tiny harness: per tick, the clock is set, the hook runs, every unfinished task ticks in order,
 * then the world moves on one tick (the simulator's step, or a scripted body's answers).
 */
final class Ticker {
    private final LongConsumer clock;
    private final LongConsumer advance;
    private long tick;

    Ticker(LongConsumer clock, LongConsumer advance) {
        this.clock = clock;
        this.advance = advance;
    }

    long tick() {
        return tick;
    }

    /** One tick; returns the statuses in task order. */
    Task.Status[] once(LongConsumer hook, Task... tasks) {
        clock.accept(tick);
        hook.accept(tick);
        Task.Status[] out = new Task.Status[tasks.length];
        for (int i = 0; i < tasks.length; i++) out[i] = tasks[i].tick(tick);
        advance.accept(tick);
        tick++;
        return out;
    }

    /** Runs until every task ended (or {@code max} ticks); returns the last statuses. */
    Task.Status[] run(int max, LongConsumer hook, Task... tasks) {
        Task.Status[] last = new Task.Status[tasks.length];
        for (int i = 0; i < max; i++) {
            last = once(hook, tasks);
            boolean running = false;
            for (Task.Status s : last) running |= s == Task.Status.RUNNING;
            if (!running) return last;
        }
        return last;
    }

    Task.Status run(Task task) {
        return run(5000, t -> {}, task)[0];
    }
}
