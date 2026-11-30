package com.vulpine.mcb.core.job;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Short claims that keep bodies off each other's toes. A claim lives while tick < expiry; the
 * owner renews it only while it makes progress and releases it when done. An expired claim
 * never blocks anyone. Claims are not truth: the world decides what is done.
 */
public final class ClaimTable {
    /** The 5 s stall window: a claim whose owner stopped progressing frees itself this fast. */
    public static final long DEFAULT_TTL = 100;

    private record Claim(String owner, long expiry, long ttl) {
        boolean live(long tick) { return tick < expiry; }
    }

    private final Map<ClaimKey, Claim> claims = new HashMap<>();

    public boolean claim(ClaimKey key, String owner, long tick) {
        return claim(key, owner, tick, DEFAULT_TTL);
    }

    /** Takes or renews the key for {@code ttl} ticks; false while another owner's claim is live. */
    public boolean claim(ClaimKey key, String owner, long tick, long ttl) {
        Objects.requireNonNull(key, "key");
        if (owner.isEmpty()) throw new IllegalArgumentException("claim needs an owner");
        if (ttl <= 0) throw new IllegalArgumentException("claim ttl must be positive: " + ttl);
        if (heldByOther(key, owner, tick)) return false;
        claims.put(key, new Claim(owner, tick + ttl, ttl));
        return true;
    }

    /** Extends the owner's live claim by its own window; false if it is not the owner's or expired. */
    public boolean renew(ClaimKey key, String owner, long tick) {
        Claim c = claims.get(key);
        if (c == null || !c.live(tick) || !c.owner.equals(owner)) return false;
        claims.put(key, new Claim(owner, tick + c.ttl, c.ttl));
        return true;
    }

    public boolean release(ClaimKey key, String owner) {
        Claim c = claims.get(key);
        if (c == null || !c.owner.equals(owner)) return false;
        claims.remove(key);
        return true;
    }

    public void releaseAll(String owner) {
        claims.values().removeIf(c -> c.owner.equals(owner));
    }

    public Optional<String> owner(ClaimKey key, long tick) {
        Claim c = claims.get(key);
        return c != null && c.live(tick) ? Optional.of(c.owner) : Optional.empty();
    }

    /** Someone other than {@code owner} holds a live claim (a planner cost, a task to skip). */
    public boolean heldByOther(ClaimKey key, String owner, long tick) {
        Claim c = claims.get(key);
        return c != null && c.live(tick) && !c.owner.equals(owner);
    }

    /** The owner's live claims, sorted. */
    public List<ClaimKey> keysOf(String owner, long tick) {
        return claims.entrySet().stream()
            .filter(e -> e.getValue().owner.equals(owner) && e.getValue().live(tick))
            .map(Map.Entry::getKey)
            .sorted()
            .toList();
    }

    /** Every live claim of one kind and who holds it, sorted by key. */
    public SortedMap<ClaimKey, String> ofKind(String kind, long tick) {
        SortedMap<ClaimKey, String> out = new TreeMap<>();
        claims.forEach((key, c) -> {
            if (c.live(tick) && key.kind().equals(kind)) out.put(key, c.owner);
        });
        return out;
    }

    /** Drops expired entries (they already block nobody; this only bounds memory). */
    public void expire(long tick) {
        claims.values().removeIf(c -> !c.live(tick));
    }

    /** Entries held, live or not yet purged. */
    public int size() {
        return claims.size();
    }
}
