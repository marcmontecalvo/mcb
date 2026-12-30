package com.vulpine.mcb.core.job;

/** For tests: a stop that has a body until its ticket is cancelled, as a defence of the guard's would. */
public final class Held {
    private Held() {}

    /** Posts it; it has the body from the next hub tick. */
    public static StopTicket by(JobHub hub, String kind, String bodyId) {
        return hub.agendas().of(bodyId).orElseThrow().post(new StopRequest(kind, "test", "test", Urgency.DANGER,
            StopRequest.NO_DEADLINE, 1200, (body, at) -> new Task() {
                private Status status = Status.RUNNING;
                @Override public Status tick(long tick) { return status; }
                @Override public String reason() { return status == Status.FAILED ? "cancelled" : ""; }
                @Override public void cancel() { status = Status.FAILED; }
            }));
    }
}
