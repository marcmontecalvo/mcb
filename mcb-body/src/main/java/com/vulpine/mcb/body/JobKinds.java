package com.vulpine.mcb.body;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** The job kinds {@code job_start} can name. A new kind is one {@link #register} line in {@link #defaults}. */
final class JobKinds {
    private final Map<String, JobFactory> kinds = new TreeMap<>();

    static JobKinds defaults() {
        return new JobKinds()
                .register(ScriptJob.KIND, ScriptJob::create);
    }

    JobKinds register(String kind, JobFactory factory) {
        if (kinds.putIfAbsent(kind, factory) != null) throw new IllegalStateException("kind registered twice: " + kind);
        return this;
    }

    /** @throws IllegalArgumentException {@code unknown_kind: <kind>} */
    JobFactory factory(String kind) {
        var factory = kinds.get(kind);
        if (factory == null) throw new IllegalArgumentException("unknown_kind: " + kind);
        return factory;
    }

    Set<String> names() { return kinds.keySet(); }
}
