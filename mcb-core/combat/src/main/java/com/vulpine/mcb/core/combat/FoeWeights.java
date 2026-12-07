package com.vulpine.mcb.core.combat;

/**
 * An extra pull on a foe in a hunt: its weight is multiplied by this, so a foe weighing more is taken from further
 * off (the way a caster or a called target is). The seam where a squad's own preferences plug into the pick;
 * {@link #NONE} leaves the pick to threat and orders alone.
 */
@FunctionalInterface
public interface FoeWeights {
    /** Every foe weighs what its threat and the order say, nothing more. */
    FoeWeights NONE = uuid -> 1.0;

    /** The factor for the foe with this uuid; 1 leaves it as it is. */
    double of(String uuid);
}
