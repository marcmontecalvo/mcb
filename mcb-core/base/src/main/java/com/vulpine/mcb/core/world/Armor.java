package com.vulpine.mcb.core.world;

/**
 * What a living thing wears, as the body reads it: the three numbers that decide what a blow does to it
 * (26.3 CombatRules.getDamageAfterAbsorb, then getDamageAfterMagicAbsorb).
 *
 * @param points the ARMOR attribute (LivingEntity.getArmorValue): 0 to 30
 * @param toughness the ARMOR_TOUGHNESS attribute
 * @param protection the enchantment protection against an attack by the reader
 *     (EnchantmentHelper.getDamageProtection), summed over the worn pieces and capped at 20 where it is used
 */
public record Armor(double points, double toughness, double protection) {
    /** Nothing worn. */
    public static final Armor NONE = new Armor(0, 0, 0);

    public Armor {
        if (Double.isNaN(points) || Double.isNaN(toughness) || Double.isNaN(protection)) {
            throw new IllegalArgumentException("armor is not a number: " + points + " " + toughness + " " + protection);
        }
        // a modifier can take an attribute below zero; it never helps the wearer
        points = Math.max(0, points);
        toughness = Math.max(0, toughness);
        protection = Math.max(0, protection);
    }

    /** What a player assumes a glinting piece carries: Protection IV, the usual best (4 a piece). */
    public static final double ASSUMED_PER_PIECE = 4;

    /**
     * What a player can tell of another's armor by looking: the points and toughness (the bars are visible), and
     * the enchant glint on each worn piece, but not its levels. Each glinting piece is read as {@link #ASSUMED_PER_PIECE}
     * protection, a plain piece as none.
     *
     * @param glintingPieces how many worn armor pieces glint; at most four count
     */
    public static Armor seen(double points, double toughness, int glintingPieces) {
        return new Armor(points, toughness, ASSUMED_PER_PIECE * Math.max(0, Math.min(4, glintingPieces)));
    }

    public boolean none() {
        return points == 0 && toughness == 0 && protection == 0;
    }
}
