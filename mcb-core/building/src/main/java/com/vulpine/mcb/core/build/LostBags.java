package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Where bodies of the crew died, and what they had on them: whoever comes back goes there first, as a player does, before it has
 * despawned. Sixteen deaths on the live tower took 11,000 blocks of 47 kinds with them, the last ones for the stairs among them
 * (December 30).
 */
final class LostBags {
    /** Ticks items lie before they despawn, less the time to pick up a bagful. */
    private static final int LIES = 5_600;
    /** Ticks until what a body had on it is to be seen, once there is somebody to see it. */
    private static final int APPEARS = 60;

    private record Lost(Cell at, Set<String> items, long until, long seenBy) {}

    private final Crew crew;
    private final Map<String, Lost> lost = new HashMap<>();

    LostBags(Crew crew) {
        this.crew = crew;
    }

    /** {@code id} died at {@code at} with these items on it. */
    void died(String id, Cell at, Collection<String> items, long tick) {
        if (items.isEmpty()) return;
        Set<String> ids = new HashSet<>();
        items.forEach(i -> ids.add(ItemKey.id(i)));
        lost.put(id, new Lost(at, ids, tick + LIES, tick + APPEARS));
        crew.fallen.lying(at, ids, tick);
    }

    /** The next thing of its own the body goes for; null: it has them all, or they are gone or out of its reach. */
    Drop next(Body body, long tick, Predicate<String> carries) {
        Lost l = lost.get(body.id());
        if (l == null) return null;
        Drop d = tick > l.until ? null : crew.fallen.claimRound(body.id(), body.pose(), l.at, tick, drop -> l.items.contains(drop.item()) && carries.test(drop.item()));
        if (d == null && tick > l.seenBy) lost.remove(body.id());
        return d;
    }

    /** Its things may lie there and are not to be seen yet: it waits a moment. */
    boolean waits(String id) {
        return lost.containsKey(id);
    }
}
