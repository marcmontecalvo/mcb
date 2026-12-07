package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.body.Vitals;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Can the bot close on its target? The gap to one target across the looks of an attack job, and the targets the bot
 * has found out of its reach for now. A foe walking in, or standing still, is closed on and fought in melee; one who
 * moves as fast as the bot, or the bot slowed by a splash of slowness, keeps a gap no melee fight closes. Time is in
 * ticks. (Live series 20261124T164259Z.)
 */
public final class Pursuit {
    private static final String M = "minecraft:";

    public static final int TICKS_PER_S = 20;
    /** A sprinting player on level ground, blocks a second. */
    public static final double SPRINT_SPEED = 5.612;
    /** The speed effect's share of the base speed, per level. */
    public static final double SPEED_PER_LEVEL = 0.20;
    /** Slowness's, taken off per level (both multiply). */
    public static final double SLOWNESS_PER_LEVEL = 0.15;
    /** A gap this narrow is in reach: no kiter. */
    public static final double REACH_BAND = 4.0;
    /** The looks kept: the last five seconds. */
    public static final int WINDOW_TICKS = 100;
    /** The span a closing rate is read over, at least (1.5 s). */
    public static final int MIN_SPAN_TICKS = 30;
    /** ...when the bot is slower than the foe, which needs no long look. */
    public static final int EARLY_SPAN_TICKS = 10;
    /** A gap closing slower than this (blocks a second) is one that holds: a kiter. */
    public static final double MIN_CLOSING = 0.8;
    /** Once decided, the verdict flips back only at this closing rate (no flip every look). */
    public static final double RESUME_CLOSING = 1.6;
    /** A target the bot could not get at is left alone for ten seconds. */
    public static final int BLOCK_TICKS = 200;

    private record Look(long tick, double gap, Point foeAt) {
    }

    private String uuid;
    private final Deque<Look> looks = new ArrayDeque<>();
    private boolean ranged;
    private final Map<String, Long> blocked = new HashMap<>();

    /** The bot's sprint speed under its effects: speed adds 20% a level, slowness takes 15%, never below standing still. */
    public static double ownSpeed(List<Vitals.Effect> effects) {
        double factor = 1.0;
        for (Vitals.Effect e : effects == null ? List.<Vitals.Effect>of() : effects) {
            int levels = e.amplifier() + 1;
            if (e.id().equals(M + "speed")) factor *= 1 + SPEED_PER_LEVEL * levels;
            else if (e.id().equals(M + "slowness")) factor *= Math.max(0.0, 1 - SLOWNESS_PER_LEVEL * levels);
        }
        return SPRINT_SPEED * factor;
    }

    // --- the history ---------------------------------------------------------------

    /** The target the looks are of, or null. */
    public String uuid() {
        return uuid;
    }

    /**
     * Records a look at {@code uuid}: where the bot and the foe stand at {@code tick}. A look at another target
     * starts a fresh history; one no later than the last adds nothing.
     */
    public void observe(String uuid, long tick, Point botAt, Point foeAt) {
        if (!uuid.equals(this.uuid)) {
            this.uuid = uuid;
            ranged = false;
            looks.clear();
        }
        if (!looks.isEmpty() && tick <= looks.peekLast().tick()) return;
        looks.addLast(new Look(tick, botAt.dist(foeAt), foeAt));
        while (tick - looks.peekFirst().tick() > WINDOW_TICKS) looks.removeFirst();
    }

    /** Ticks from the oldest look kept to the newest. */
    public long span() {
        return looks.isEmpty() ? 0 : looks.peekLast().tick() - looks.peekFirst().tick();
    }

    private Double rate(int least) {
        if (span() < Math.max(1, least)) return null;
        Look first = looks.peekFirst();
        Look last = looks.peekLast();
        return (first.gap() - last.gap()) * TICKS_PER_S / (last.tick() - first.tick());
    }

    /** Blocks a second the gap shrank over the window (negative: it grew), or null before the looks span {@link #MIN_SPAN_TICKS}. */
    public Double closingRate() {
        return rate(MIN_SPAN_TICKS);
    }

    /** Blocks a second the foe itself moved over the window (null: too short). */
    public Double foeSpeed() {
        if (span() < EARLY_SPAN_TICKS) return null;
        Look first = looks.peekFirst();
        Look last = looks.peekLast();
        return first.foeAt().dist(last.foeAt()) * TICKS_PER_S / (last.tick() - first.tick());
    }

    // --- the verdict ---------------------------------------------------------------

    /**
     * Whether the foe keeps out of melee: the gap is wider than the reach and is not shrinking. {@code speed} is the
     * bot's own ({@link #ownSpeed}): a bot slower than the foe's measured pace needs only a moment's look to know
     * it; otherwise the gap must hold over {@link #MIN_SPAN_TICKS}. Once decided it stays decided until the gap
     * closes at {@link #RESUME_CLOSING}, so the weapon does not change every look.
     */
    public boolean cannotClose(double speed) {
        if (looks.isEmpty() || looks.peekLast().gap() <= REACH_BAND) {
            ranged = false;
            return false;
        }
        Double pace = foeSpeed();
        boolean slower = pace != null && speed < pace;
        Double rate = rate(slower ? EARLY_SPAN_TICKS : MIN_SPAN_TICKS);
        if (rate == null) return ranged;
        ranged = rate < (ranged ? RESUME_CLOSING : MIN_CLOSING);
        return ranged;
    }

    // --- targets out of reach ------------------------------------------------------

    /** Leaves {@code uuid} alone for {@link #BLOCK_TICKS}: the bot found no way to it. */
    public void block(String uuid, long tick) {
        blocked.put(uuid, tick + BLOCK_TICKS);
    }

    public void clearBlock(String uuid) {
        blocked.remove(uuid);
    }

    /** The targets still left alone at {@code tick}. */
    public Set<String> blocked(long tick) {
        blocked.values().removeIf(end -> end <= tick);
        return new HashSet<>(blocked.keySet());
    }
}
