package com.vulpine.mcb.body;

import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.nav.NavOutcome;
import com.vulpine.mcb.core.world.Cell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The goto op's replies: {@code goto_done} / {@code goto_failed} with nav's reason code and its outcome as plain data. */
final class GotoReply {
    private GotoReply() {}

    static String type(NavOutcome outcome) {
        return outcome.arrived() ? "goto_done" : "goto_failed";
    }

    static Map<String, Object> finished(long sequence, NavOutcome outcome) {
        var data = new LinkedHashMap<String, Object>();
        data.put("request_sequence", sequence);
        data.put("reason", outcome.reason());
        data.put("detail", outcome.text());
        data.put("outcome", outcome(outcome));
        return data;
    }

    /** Refused before a walk started (bad request, busy body): no outcome. */
    static Map<String, Object> refused(long sequence, String reason, String detail) {
        var data = new LinkedHashMap<String, Object>();
        data.put("request_sequence", sequence);
        data.put("reason", reason);
        data.put("detail", detail);
        return data;
    }

    static Map<String, Object> outcome(NavOutcome o) {
        var out = new LinkedHashMap<String, Object>();
        if (o.end() != null) out.put("end", List.of(round(o.end().x()), round(o.end().y()), round(o.end().z())));
        if (o.spot() != null) out.put("spot", JobPayload.cellList(o.spot()));
        out.put("targets", o.targets().stream().map(JobPayload::cellList).toList());
        out.put("ticks", o.ticks());
        out.put("plans", o.plans());
        out.put("replans", o.replans());
        out.put("last_plan", o.lastPlan());
        out.put("motor_reason", o.motorReason());
        out.put("boxed_in", o.boxedIn());
        out.put("damage", o.damage());
        out.put("no_spot_why", o.noSpotWhy());
        var placed = new ArrayList<Object>();
        for (Cell c : o.placed()) placed.add(JobPayload.cellList(c));
        out.put("placed", placed);
        var broken = new ArrayList<Object>();
        o.broken().forEach((c, state) -> broken.add(List.of(c.x(), c.y(), c.z(), state)));
        out.put("broken", broken);
        return out;
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
