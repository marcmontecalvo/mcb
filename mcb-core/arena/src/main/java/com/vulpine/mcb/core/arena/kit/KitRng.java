package com.vulpine.mcb.core.arena.kit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/**
 * The deterministic generator behind every kit roll: SplitMix64 with bounded rejection sampling, so a seed gives the same
 * rolls on every JVM and the choice is unbiased. (Python's Mersenne Twister cannot be reproduced here; the seed contract
 * is "same seed, same rolls" within the mod.)
 */
final class KitRng {
    private long state;

    KitRng(long seed) {
        this.state = seed;
    }

    /** The generator for one player's n-th respawn: sha256 of {@code seed:player:index}. */
    static KitRng forRespawn(long seed, String player, int respawnIndex) {
        try {
            var digest = MessageDigest.getInstance("SHA-256")
                    .digest((seed + ":" + player.strip().toLowerCase(java.util.Locale.ROOT) + ":" + respawnIndex)
                            .getBytes(StandardCharsets.UTF_8));
            long head = 0;
            for (int i = 0; i < 8; i++) head = (head << 8) | (digest[i] & 0xFF);
            return new KitRng(head);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is a required JDK algorithm", e);
        }
    }

    long nextLong() {
        long z = (state += 0x9E3779B97F4A7C15L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** A uniform value in {@code [0, bound)}. */
    int below(int bound) {
        if (bound <= 0) throw new IllegalArgumentException("bound must be positive");
        long limit = Long.MAX_VALUE - (Long.MAX_VALUE % bound);
        long r;
        do {
            r = nextLong() >>> 1;
        } while (r >= limit);
        return (int) (r % bound);
    }

    <T> T choice(List<T> values) {
        return values.get(below(values.size()));
    }
}
