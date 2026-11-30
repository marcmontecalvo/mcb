package com.vulpine.mcb.core.reach;

import java.util.List;

/** A standing spot and the pending work done from it, in an order that works (each item checked on the world after the ones before). */
public record SpotWork(Spot spot, List<Work> works) {
    public SpotWork {
        works = List.copyOf(works);
    }
}
