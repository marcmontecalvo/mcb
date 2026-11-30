package com.vulpine.mcb.core.nav;

import java.util.Map;

/**
 * Where the walk's structured events go (mcb-body: the body event log). Names and fields are
 * listed in API.md; the battery and analysis scripts read plan_accepted / plan_finished.
 */
public interface NavEvents {
    void event(String name, Map<String, Object> fields);

    NavEvents NONE = (name, fields) -> { };
}
