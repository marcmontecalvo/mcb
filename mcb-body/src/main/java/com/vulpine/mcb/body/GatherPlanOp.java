package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import com.vulpine.mcb.core.gather.GatherPlanner;
import com.vulpine.mcb.core.gather.PlanQuery;
import com.vulpine.mcb.core.item.GamePack;

import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * {@code gather_plan}: what the gather planner would do for {@code {want, inventory}} ({@link PlanQuery}). It reads
 * nothing of the world and changes nothing. Replies {@code gather_plan_done} with the plan, or
 * {@code gather_plan_failed} ({@code reason} code, {@code detail}). One server tick.
 */
final class GatherPlanOp {
    private GatherPlanOp() {}

    private static final Gson GSON = new Gson();
    private static final Type REQUEST = new TypeToken<Map<String, Object>>() { }.getType();

    static void run(JsonObject request, long sequence, BiConsumer<String, Map<String, Object>> emit) {
        try {
            var reply = new LinkedHashMap<String, Object>(PlanQuery.answer(new GatherPlanner(GamePack.vanilla()),
                    GSON.fromJson(request, REQUEST)));
            reply.put("request_sequence", sequence);
            emit.accept("gather_plan_done", reply);
        } catch (RuntimeException error) {
            String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
            int colon = message.indexOf(':');
            emit.accept("gather_plan_failed", Map.of("request_sequence", sequence,
                    "reason", colon < 0 ? message : message.substring(0, colon),
                    "detail", colon < 0 ? "" : message.substring(colon + 1).strip()));
        }
    }
}
