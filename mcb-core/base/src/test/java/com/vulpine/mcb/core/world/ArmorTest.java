package com.vulpine.mcb.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** What a living thing wears, as the body reads it: armor points, toughness and the enchantment protection against a blow. */
class ArmorTest {
    @Test
    void noArmorIsNone() {
        assertTrue(Armor.NONE.none());
        assertEquals(new Armor(0, 0, 0), Armor.NONE);
        assertFalse(new Armor(2, 0, 0).none());
        assertFalse(new Armor(0, 2, 0).none());
        assertFalse(new Armor(0, 0, 1).none());
    }

    @Test
    void aNegativeValueIsReadAsNone() {
        // an attribute can dip below zero with a modifier; it never helps the target
        assertEquals(new Armor(0, 0, 0), new Armor(-3, -1, -2));
        assertThrows(IllegalArgumentException.class, () -> new Armor(Double.NaN, 0, 0));
    }

    @Test
    void anEntityWithoutArmorWearsNone() {
        Entity e = new Entity("u", "minecraft:zombie", 0, 0, 0, 0.6, 1.95, null, false, false);
        assertSame(Armor.NONE, e.armor());
        assertEquals(Armor.NONE, new Entity("u", "minecraft:zombie", 0, 0, 0, 0.6, 1.95, null, false, false, Set.of()).armor());
        assertEquals(Armor.NONE, new Entity("u", "minecraft:zombie", 0, 0, 0, 0.6, 1.95, null, false, false, Set.of(), null).armor());
        Armor iron = new Armor(15, 0, 4);
        Entity armored = new Entity("u", "minecraft:zombie", 0, 0, 0, 0.6, 1.95, null, false, false, Set.of(), null, iron);
        assertEquals(iron, armored.armor());
        assertEquals(Armor.NONE, new Entity("u", "minecraft:zombie", 0, 0, 0, 0.6, 1.95, null, false, false, Set.of(), null, null).armor());
    }

    @Test
    void aPlayerSeesTheGlintNotTheLevels() {
        // each glinting worn piece is read as a good protection enchant; plain pieces add nothing
        assertEquals(new Armor(15, 2, 0), Armor.seen(15, 2, 0));
        assertEquals(new Armor(20, 2, 8), Armor.seen(20, 2, 2));
        assertEquals(new Armor(20, 2, 16), Armor.seen(20, 2, 4));
        // never more than four pieces, never more than the game's cap of 20
        assertEquals(new Armor(20, 2, 16), Armor.seen(20, 2, 9));
        assertEquals(Armor.NONE, Armor.seen(0, 0, 0));
        assertEquals(Armor.NONE, Armor.seen(-3, 0, -1));
    }
}
