package com.vulpine.mcb.core.nav;

/**
 * What the cold does to the body: freeze ticks (0..140, 140 is fully frozen: 1 damage every 2 seconds and a slower
 * walk), whether the body sits inside powder snow now, whether leather boots are on (they hold the body up on powder snow), and whether any leather armour piece is
 * worn (it stops the freezing: {@code LivingEntity.canFreeze}).
 */
public record Frost(int ticksFrozen, boolean leatherBoots, boolean leatherArmour, boolean inPowderSnow) {
    public static final int FULL = 140;
    /** Thawed and bare: the default for a body that carries no leather. */
    public static final Frost NONE = new Frost(0, false, false, false);

    public Frost {
        ticksFrozen = Math.max(0, Math.min(FULL, ticksFrozen));
        leatherArmour |= leatherBoots;
    }

    public Frost(int ticksFrozen, boolean leatherBoots, boolean leatherArmour) { this(ticksFrozen, leatherBoots, leatherArmour, false); }

    public boolean frozen() { return ticksFrozen >= FULL; }

    public boolean freezing() { return ticksFrozen > 0; }

    /** 0 to 1, as the game's {@code getPercentFrozen}. */
    public double percent() { return ticksFrozen / (double) FULL; }

    /** Whether powder snow would freeze this body (no leather piece worn). */
    public boolean canFreeze() { return !leatherArmour; }
}
