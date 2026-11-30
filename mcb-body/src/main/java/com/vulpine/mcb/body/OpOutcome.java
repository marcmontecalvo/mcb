package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.ActionHandle;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Settles a job body's action from the reply event of the op it ran ({@code <op>_done} / {@code <op>_failed}), so a
 * job and a bridge client learn the same outcome from the same code. The failure's short code is the op's own reason
 * up to the first colon ({@code cancelled:job_cancel} reads {@code cancelled}, the rest is the detail). Pure: tested
 * by {@code OpOutcomeTest}.
 */
final class OpOutcome {
    private OpOutcome() {}

    /** True for an op's final reply. */
    static boolean settles(String type) {
        return type.endsWith("_done") || type.endsWith("_failed");
    }

    static void settle(ActionHandle handle, String type, Map<String, Object> data) {
        if (type.endsWith("_failed")) {
            String reason = String.valueOf(data.getOrDefault("reason", "failed"));
            int colon = reason.indexOf(':');
            String code = colon < 0 ? reason : reason.substring(0, colon);
            String detail = colon < 0 ? "" : reason.substring(colon + 1);
            if (data.containsKey("placed")) detail = (detail.isEmpty() ? "" : detail + " ") + "placed=" + data.get("placed");
            handle.fail(code.isEmpty() ? "failed" : code, detail);
            return;
        }
        handle.done(detail(data), contents(data.get("contents")));
    }

    /** A container's {@code contents} ({@code [{slot, item, count}]}) as item totals; empty for any other reply. */
    static Map<String, Integer> contents(Object contents) {
        var out = new TreeMap<String, Integer>();
        if (!(contents instanceof List<?> rows)) return out;
        for (var row : rows) {
            if (!(row instanceof Map<?, ?> entry)) continue;
            if (!(entry.get("item") instanceof String item) || !(entry.get("count") instanceof Number count)) continue;
            out.merge(item, count.intValue(), Integer::sum);
        }
        return out;
    }

    /** The fields a log reader wants first; the full reply is in the event log under the same request_sequence. */
    private static String detail(Map<String, Object> data) {
        for (String key : List.of("placed", "broken", "after", "crafted_items", "item")) {
            if (data.containsKey(key)) return key + "=" + data.get(key);
        }
        return "";
    }
}
