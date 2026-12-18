package com.vulpine.mcb.core.job;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One entry of the hub's append-only event list; {@code seq} is the read cursor (1, 2, ...). A job's events start with
 * {@code job_}; a body agenda's stops with {@code stop_}, and the conflicts of a body it holds with {@code body_}.
 */
public record JobEvent(long seq, long tick, String jobId, String type, Map<String, Object> data) {
    public JobEvent {
        if (!(type.startsWith("job_") || type.startsWith("stop_") || type.startsWith("body_"))) {
            throw new IllegalArgumentException("event types start with job_, stop_ or body_: " + type);
        }
        data = Collections.unmodifiableMap(new LinkedHashMap<>(data));
    }
}
