package com.vulpine.mcb.core.arena.lobby;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bots that start when a test says so. */
final class FakeFleet implements Fleet {
    final Map<String, Boolean> running = new LinkedHashMap<>();
    final Set<String> refused = new HashSet<>();
    final List<String> asked = new ArrayList<>();
    boolean instant;

    @Override public List<Row> rows() {
        return running.entrySet().stream().map(e -> new Row(e.getKey(), e.getValue(), null)).toList();
    }

    @Override public String add(String id, String name) {
        asked.add("add " + id + " " + name);
        if (refused.contains(id)) return "no room for " + id;
        running.put(id, instant);
        return null;
    }

    @Override public String restart(String id, String name) {
        asked.add("restart " + id + " " + name);
        if (refused.contains(id)) return "no restart of " + id;
        running.computeIfPresent(id, (k, v) -> instant);
        return null;
    }

    @Override public void remove(String id) {
        asked.add("remove " + id);
        running.remove(id);
    }
}
