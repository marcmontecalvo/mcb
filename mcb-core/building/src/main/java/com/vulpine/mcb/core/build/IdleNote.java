package com.vulpine.mcb.core.build;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Why a body waits, said once per change. A body's idle reason lives only in its stats (the snapshot), so a log
 * could not say what an idle stretch was for: a body that sat 150 ticks with the last cells set aside left no trace of
 * why. This is the line that does ({@code job_idle}, lab level only): the reason, what is left in the pool, how much of
 * it is set aside, and whether the body is shut in. It is made when one of those changes, not on every tick of a wait,
 * and a body that worked in between tells its next idle even when that reads the same.
 */
final class IdleNote {
    private final String body;
    private List<Object> told;

    IdleNote(String body) {
        this.body = body;
    }

    /** The event's data when this idle differs from the last one told; null when it is the same. */
    Map<String, Object> changed(String why, int cells, int deferred, boolean marooned) {
        List<Object> now = List.of(why, cells, deferred, marooned);
        if (now.equals(told)) return null;
        told = now;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("body", body);
        data.put("why", why);
        data.put("cells", cells);
        data.put("deferred", deferred);
        data.put("marooned", marooned);
        return data;
    }

    /** The body did something: its next idle is told afresh. */
    void working() {
        told = null;
    }
}
