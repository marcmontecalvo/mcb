package com.vulpine.mcb.core.arena.kit;

import java.util.List;

/** A validated kit: the id is null for a spec that has not been saved with an explicit one. */
public record Kit(String id, String name, String description, List<GiveEntry> items) {
    public Kit {
        items = List.copyOf(items);
    }
}
