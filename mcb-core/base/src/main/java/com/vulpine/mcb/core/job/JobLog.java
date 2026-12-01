package com.vulpine.mcb.core.job;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The hub's numbered events, the newest of them readable. */
final class JobLog {
    private final List<JobEvent> events = new ArrayList<>();
    private final int keep;
    private long seq;

    /** At least {@code keep} of the newest events stay readable. */
    JobLog(int keep) {
        this.keep = keep;
    }

    void add(long tick, String jobId, String type, Map<String, Object> data) {
        JobEvent event = new JobEvent(seq + 1, tick, jobId, type, data);
        seq = event.seq();
        events.add(event);
        if (events.size() > 2 * keep) events.subList(0, events.size() - keep).clear();
    }

    List<JobEvent> after(long after) {
        long first = seq - events.size(); // seq of the newest event already dropped
        int from = (int) Math.min(Math.max(after - first, 0), events.size());
        return List.copyOf(events.subList(from, events.size()));
    }

    long cursor() {
        return seq;
    }
}
