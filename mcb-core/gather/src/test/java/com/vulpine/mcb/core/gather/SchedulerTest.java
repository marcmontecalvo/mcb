package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.Golden;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SchedulerTest {
    @Test
    void matchesPythonOrder() {
        var cases = Golden.files().json("gather/plan.json").getAsJsonObject().getAsJsonArray("schedules");
        for (var entry : cases) {
            var row = entry.getAsJsonObject();
            Map<String, List<String>> tasks = new LinkedHashMap<>();
            Map<String, String> groups = new LinkedHashMap<>();
            for (var pair : row.getAsJsonArray("groups")) {
                var a = pair.getAsJsonArray();
                String key = a.get(0).getAsString();
                tasks.put(key, List.of(key));
                groups.put(key, a.get(1).getAsString());
            }
            Map<String, Set<String>> deps = new LinkedHashMap<>();
            for (var pair : row.getAsJsonArray("deps")) {
                var a = pair.getAsJsonArray();
                var keys = new LinkedHashSet<String>();
                a.get(1).getAsJsonArray().forEach(key -> keys.add(key.getAsString()));
                deps.put(a.get(0).getAsString(), keys);
            }
            var order = new ArrayList<String>();
            row.getAsJsonArray("order").forEach(key -> order.add(key.getAsString()));
            assertEquals(order, Scheduler.order(tasks, deps, groups::get), row.get("name").getAsString());
        }
    }
}
