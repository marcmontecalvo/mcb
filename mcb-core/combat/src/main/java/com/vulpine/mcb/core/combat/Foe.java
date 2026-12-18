package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.world.Armor;

/**
 * What a weapon is chosen against: the target's type (Smite and Bane of Arthropods read it) and what it wears.
 *
 * @param type the entity type id, or null when it is not known
 */
public record Foe(String type, Armor armor) {
    public Foe {
        armor = armor == null ? Armor.NONE : armor;
    }

    /** A target whose armor is not known: taken as unarmored. */
    public static Foe of(String type) {
        return new Foe(type, Armor.NONE);
    }
}
