package com.vulpine.mcb.core.arena.kit;

import java.util.List;

/** A kit as the library holds it: built-ins are read-only and carry no timestamps. */
public record StoredKit(String id, String name, String description, List<GiveEntry> items, boolean builtin,
        String createdAt, String updatedAt) {
    public StoredKit {
        items = List.copyOf(items);
    }
}
