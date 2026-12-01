package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import java.util.LinkedHashSet;
import java.util.Set;

/** Each worker owns its order. The hub's shared claims arbitrate their live targets. */
final class StepBoard {
    private final ClaimTable claims;
    private final String owner;
    private final Set<ClaimKey> held = new LinkedHashSet<>();
    private final Set<ClaimKey> pending = new LinkedHashSet<>();

    StepBoard(ClaimTable claims, String owner) {
        this.claims = claims;
        this.owner = owner;
    }

    boolean busy(ClaimKey key, long tick) {
        return claims.heldByOther(key, owner, tick);
    }

    boolean owns(ClaimKey key, long tick) {
        return claims.owner(key, tick).filter(owner::equals).isPresent();
    }

    boolean take(ClaimKey key, long tick) {
        return take(key, tick, ClaimTable.DEFAULT_TTL);
    }

    boolean take(ClaimKey key, long tick, long ttl) {
        if (!claims.claim(key, owner, tick, ttl)) return false;
        held.add(key);
        return true;
    }

    void renew(long tick) {
        held.forEach(key -> {
            if (!pending.contains(key)) claims.renew(key, owner, tick);
        });
    }

    void holdUntil(ClaimKey key, long tick, long ttl) {
        if (take(key, tick, ttl)) pending.add(key);
    }

    void release(ClaimKey key) {
        claims.release(key, owner);
        held.remove(key);
        pending.remove(key);
    }

    void releaseWork() {
        for (var key : Set.copyOf(held)) if (!pending.contains(key)) release(key);
    }

    void releaseAll() {
        for (var key : Set.copyOf(held)) release(key);
    }
}
