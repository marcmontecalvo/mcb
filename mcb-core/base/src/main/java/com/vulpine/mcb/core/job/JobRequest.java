package com.vulpine.mcb.core.job;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Someone asks for a job.
 *
 * @param payload what to do, as plain Java (maps, lists, strings, numbers, booleans); read it with {@link JobPayload}
 */
public record JobRequest(String id, String kind, Map<String, Object> payload) {
    public JobRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        payload = Collections.unmodifiableMap(new LinkedHashMap<>(payload));
    }
}
