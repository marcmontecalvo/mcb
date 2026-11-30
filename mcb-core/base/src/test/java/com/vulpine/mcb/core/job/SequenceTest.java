package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SequenceTest {
    /** A task that settles when the test says so. */
    private static final class Manual implements Task {
        Status status = Status.RUNNING;
        String reason = "";
        int ticks;
        boolean cancelled;

        @Override public Status tick(long tick) { ticks++; return status; }
        @Override public String reason() { return reason; }
        @Override public void cancel() { cancelled = true; status = Status.FAILED; reason = "cancelled"; }
        void done() { status = Status.DONE; }
        void fail(String why) { status = Status.FAILED; reason = why; }
    }

    @Test
    void runsTasksInOrder() {
        Manual a = new Manual(), b = new Manual();
        Sequence s = new Sequence(List.of(a, b));
        assertEquals(Task.Status.RUNNING, s.tick(1));
        assertEquals(0, b.ticks);
        a.done();
        assertEquals(Task.Status.RUNNING, s.tick(2));
        assertEquals(1, b.ticks);
        b.done();
        assertEquals(Task.Status.DONE, s.tick(3));
        assertEquals("", s.reason());
    }

    @Test
    void startsTheNextTaskOnTheTickTheLastOneEnds() {
        Manual a = new Manual(), b = new Manual();
        a.done();
        Sequence s = new Sequence(List.of(a, b));
        s.tick(1);
        assertEquals(1, b.ticks);
    }

    @Test
    void stopsAtTheFirstFailure() {
        Manual a = new Manual(), b = new Manual();
        Sequence s = new Sequence(List.of(a, b));
        a.fail("unreachable");
        assertEquals(Task.Status.FAILED, s.tick(1));
        assertEquals("unreachable", s.reason());
        assertEquals(0, b.ticks);
        assertEquals(Task.Status.FAILED, s.tick(2));
        assertEquals(1, a.ticks);
    }

    @Test
    void anEmptySequenceIsDone() {
        assertEquals(Task.Status.DONE, new Sequence(List.of()).tick(1));
    }

    @Test
    void aFinishedSequenceKeepsItsStatus() {
        Manual a = new Manual();
        a.done();
        Sequence s = new Sequence(List.of(a));
        s.tick(1);
        assertEquals(Task.Status.DONE, s.tick(2));
        assertEquals(1, a.ticks);
    }

    @Test
    void cancelCancelsTheCurrentTaskAndFails() {
        Manual a = new Manual(), b = new Manual();
        Sequence s = new Sequence(List.of(a, b));
        s.tick(1);
        s.cancel();
        assertTrue(a.cancelled);
        assertFalse(b.cancelled);
        assertEquals(Task.Status.FAILED, s.tick(2));
        assertEquals("cancelled", s.reason());
    }

    @Test
    void cancelAfterTheEndChangesNothing() {
        Manual a = new Manual();
        a.done();
        Sequence s = new Sequence(List.of(a));
        s.tick(1);
        s.cancel();
        assertEquals(Task.Status.DONE, s.tick(2));
    }

    @Test
    void takesAnImmutableCopyOfTheList() {
        List<Task> source = new ArrayList<>();
        Manual a = new Manual();
        source.add(a);
        Sequence s = new Sequence(source);
        source.add(new Manual());
        a.done();
        assertEquals(Task.Status.DONE, s.tick(1));
        assertThrows(NullPointerException.class, () -> new Sequence(null));
    }
}
