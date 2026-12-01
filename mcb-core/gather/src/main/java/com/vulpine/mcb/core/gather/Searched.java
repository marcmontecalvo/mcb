package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The places the bodies of a job have looked for a source from in vain, and where each is on its way to look. */
final class Searched {
    private final Map<String, Set<Cell>> inVain = new HashMap<>();
    private final Map<String, Cell> going = new HashMap<>();

    void inVain(String source, Cell from) { inVain.computeIfAbsent(source, ignored -> new HashSet<>()).add(from); }

    boolean seen(String source, Cell from) { return inVain.getOrDefault(source, Set.of()).contains(from); }

    void going(String body, Cell to) { going.put(body, to); }

    void there(String body) { going.remove(body); }

    boolean another(String body, Cell to) {
        return going.entrySet().stream().anyMatch(e -> e.getValue().equals(to) && !e.getKey().equals(body));
    }
}
