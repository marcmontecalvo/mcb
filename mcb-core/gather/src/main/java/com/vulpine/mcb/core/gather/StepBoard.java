package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import java.util.LinkedHashSet;
import java.util.Set;

/** The targets one worker holds for the work in hand. The hub's shared claims arbitrate them. */
final class StepBoard {
    private final ClaimTable claims;
    private final String owner;
    private final Set<ClaimKey> held = new LinkedHashSet<>();

    StepBoard(ClaimTable claims, String owner) {
        this.claims = claims;
        this.owner = owner;
    }

    boolean busy(ClaimKey key, long tick) {
        return claims.heldByOther(key, owner, tick);
    }

    /** Takes the key, or takes it again: a claim that lapsed while nobody else wanted it was never lost. */
    boolean take(ClaimKey key, long tick) {
        if (!claims.claim(key, owner, tick)) {
            held.remove(key);
            return false;
        }
        held.add(key);
        return true;
    }

    void renew(long tick) {
        for (var key : Set.copyOf(held)) take(key, tick);
    }

    void release(ClaimKey key) {
        claims.release(key, owner);
        held.remove(key);
    }

    void releaseAll() {
        for (var key : Set.copyOf(held)) release(key);
    }
}
