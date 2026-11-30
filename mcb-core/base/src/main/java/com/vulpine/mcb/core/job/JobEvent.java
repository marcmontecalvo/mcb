package com.vulpine.mcb.core.job;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** One entry of the hub's append-only event list; {@code seq} is the read cursor (1, 2, ...). */
public record JobEvent(long seq, long tick, String jobId, String type, Map<String, Object> data) {
    public JobEvent {
        if (!type.startsWith("job_")) throw new IllegalArgumentException("job event types start with job_: " + type);
        data = Collections.unmodifiableMap(new LinkedHashMap<>(data));
    }
}
