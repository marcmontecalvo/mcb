package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/** Routes and stop work for the agenda tests. */
final class AgendaFixtures {
    private AgendaFixtures() { }

    /** A route that records what the agenda asked of it; it declares break points when told to. */
    static class TestRoute implements Route {
        final List<String> calls = new ArrayList<>();
        final List<StopTicket> yielded = new ArrayList<>();
        final List<StopTicket> rejoined = new ArrayList<>();
        Pause pause = Pause.BUSY;
        boolean declares = true;
        boolean guarded = true;
        String ended = "";

        @Override public Pause pause() { return pause; }
        @Override public boolean declaresBreaks() { return declares; }
        @Override public void yieldBody(StopTicket stop) { calls.add("yield " + stop.request().kind()); yielded.add(stop); }
        @Override public void letGo(String reason) { calls.add("letGo " + reason); }
        @Override public void rejoin(StopTicket last) { calls.add("rejoin " + last.request().kind()); rejoined.add(last); }
        @Override public void end(String reason) { calls.add("end " + reason); ended = reason; }
        @Override public boolean guarded() { return guarded; }

        long count(String prefix) { return calls.stream().filter(c -> c.startsWith(prefix)).count(); }
    }

    /** Work that runs {@code ticks} ticks then ends with {@code end}; records its starts, cancels and the body it was given. */
    static final class Script implements StopWork {
        final int ticks;
        final Task.Status end;
        final String why;
        final List<Body> bodies = new ArrayList<>();
        final List<String> log = new ArrayList<>();
        int cancels;
        int ran;
        BiFunction<Body, Long, Task> custom;

        Script(int ticks) { this(ticks, Task.Status.DONE, ""); }

        Script(int ticks, Task.Status end, String why) {
            this.ticks = ticks;
            this.end = end;
            this.why = why;
        }

        @Override
        public Task start(Body body, long tick) {
            bodies.add(body);
            log.add("start@" + tick);
            if (custom != null) return custom.apply(body, tick);
            return new Task() {
                private Status status = Status.RUNNING;
                private String reason = "";

                @Override
                public Status tick(long t) {
                    if (status != Status.RUNNING) return status;
                    ran++;
                    if (ran >= ticks) {
                        status = end;
                        reason = end == Status.FAILED ? why : "";
                    }
                    return status;
                }

                @Override public String reason() { return reason; }

                @Override
                public void cancel() {
                    if (status != Status.RUNNING) return;
                    cancels++;
                    status = Status.FAILED;
                    reason = "cancelled";
                }
            };
        }
    }
}
