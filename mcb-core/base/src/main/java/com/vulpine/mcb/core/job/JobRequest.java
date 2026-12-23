package com.vulpine.mcb.core.job;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Someone asks for a job.
 *
 * @param payload  what to do, as plain Java (maps, lists, strings, numbers, booleans); read it with {@link JobPayload}
 * @param progress how far an earlier run of the same request got ({@link Job.Saved#progress}), for the job to go on from;
 *                 empty for a new one. The hub fills it in ({@link JobHub#unpark}), never who asks.
 */
public record JobRequest(String id, String kind, Map<String, Object> payload, Map<String, Object> progress) {
    public JobRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        payload = Collections.unmodifiableMap(new LinkedHashMap<>(payload));
        progress = Collections.unmodifiableMap(new LinkedHashMap<>(progress));
    }

    public JobRequest(String id, String kind, Map<String, Object> payload) {
        this(id, kind, payload, Map.of());
    }
}
