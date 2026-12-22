package com.vulpine.mcb.core.sim.physics;

/**
 * Powder snow and the freezing it brings. A hook slice of {@link PlayerPhysics}. Numbers are Minecraft 26.3's:
 * PowderSnowBlock.entityInside (stuck multiplier 0.9, 1.5, 0.9, the fall forgiven), Entity.move (a stuck move is scaled
 * and then the whole velocity is zeroed), LivingEntity.aiStep (freeze ticks: +1 a tick inside, +2 when the box reaches another snow cell (measured live), -2 outside, capped at
 * 140; 1 damage every 40 ticks at the cap; a movement speed modifier of -0.05 a full freeze) and canFreeze (any leather
 * armour piece is immune). The block's collision shape and its being climbable live in {@link PhysicsWorld} (see
 * docs/MOVEMENT_RULES.md).
 */
public final class PowderSnow {
    /** {@code LivingEntity.BASE_TICKS_REQUIRED_TO_FREEZE} and {@code FREEZE_HURT_FREQUENCY}. */
    public static final int FULL_FREEZE = 140, HURT_EVERY = 40;
    private static final double[] STUCK = {.8999999761581421, 1.5, .8999999761581421};
    /** The walk speed attribute (0.1) loses 0.05 at a full freeze. */
    private static final double WALK = .1f;
    private static final float FREEZE_SLOWDOWN = -.05f;

    private final PlayerPhysics body;
    private boolean leatherBoots, immune, inside;
    private int cells;
    private int ticksFrozen;
    private long tickCount;

    PowderSnow(PlayerPhysics body) {
        this.body = body;
    }

    /** Whether leather boots are on the feet: they hold the body up on powder snow, and they are armour against freezing. */
    public void leatherBoots(boolean on) { leatherBoots = on; }

    public boolean leatherBoots() { return leatherBoots; }

    /** Whether any piece of leather armour is worn (or the body cannot freeze): freezing does nothing to it. */
    public void freezeImmune(boolean on) { immune = on; }

    /** {@code LivingEntity.canFreeze}: leather armour of any piece, boots included, stops the freezing. */
    public boolean canFreeze() { return !immune && !leatherBoots; }

    /** Whether the body was in powder snow when its last tick ended. */
    public boolean inPowderSnow() { return inside; }

    public int ticksFrozen() { return ticksFrozen; }

    public void ticksFrozen(int ticks) { ticksFrozen = Math.max(0, ticks); }

    /** {@code getPercentFrozen}: 0 to 1. */
    public double percentFrozen() { return Math.min(ticksFrozen, FULL_FREEZE) / (double) FULL_FREEZE; }

    public boolean fullyFrozen() { return ticksFrozen >= FULL_FREEZE; }

    /** What the frost does to the walk speed: 1 thawed, a half frozen solid. */
    public double speedFactor() { return ticksFrozen > 0 ? (WALK + FREEZE_SLOWDOWN * (float) percentFrozen()) / WALK : 1; }

    /** The scale of the next move while the body sits in powder snow, null otherwise. */
    double[] stuck() { return inside ? STUCK : null; }

    /** Whether leather boots hold the body on top of powder snow (the world reads this from the stance). */
    boolean walksOn() { return leatherBoots; }

    /** The start of a tick. */
    void begin(int snowCells) {
        // the first tick of a body that starts in the snow: nothing has flagged it as inside yet
        if (tickCount == 0 && snowCells > 0) {
            inside = true;
            cells = snowCells;
        }
        tickCount++;
    }

    /**
     * The end of a tick: the block effects (stuck, and a fall that is over) and the freezing (LivingEntity.aiStep).
     * {@code snowCells} is how many powder snow cells the body's box overlaps.
     */
    void end(int snowCells) {
        boolean was = inside;
        inside = snowCells > 0;
        if (inside) body.forgiveFall();
        // recorded in 26.3: a tick in which the box reaches one more powder snow cell than the tick before, while
        // already inside, freezes twice (the entry tick itself counts once)
        int step = inside && was && snowCells > cells ? 2 : 1;
        cells = snowCells;
        if (inside && canFreeze()) ticksFrozen = Math.min(FULL_FREEZE, ticksFrozen + step);
        else ticksFrozen = Math.max(0, ticksFrozen - 2);
        if (tickCount % HURT_EVERY == 0 && fullyFrozen() && canFreeze()) body.take(1);
    }
}
