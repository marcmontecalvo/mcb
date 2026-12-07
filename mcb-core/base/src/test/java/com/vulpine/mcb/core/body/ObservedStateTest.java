package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.vulpine.mcb.core.world.Entity;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The absorption, fire, slots and velocity a body reports, and the old constructors that leave them out. */
class ObservedStateTest {
    @Test
    void vitalsWithoutTheNewFieldsAreNeitherAbsorbingNorBurning() {
        Vitals v = new Vitals(20, 20, 20, 5);
        assertEquals(0.0, v.absorption());
        assertEquals(0, v.fireTicks());
        assertEquals(0, new Vitals(20, 20, 20, 5, List.of()).fireTicks());
    }

    @Test
    void vitalsKeepAbsorptionAndFireAcrossEffectChanges() {
        Vitals v = new Vitals(10, 20, 15, 1, List.of(), 4.0, 90);
        Vitals now = v.withEffects(List.of(new Vitals.Effect("minecraft:speed", 0, 100)));
        assertEquals(4.0, now.absorption());
        assertEquals(90, now.fireTicks());
        assertThrows(IllegalArgumentException.class, () -> new Vitals(10, 20, 15, 1, List.of(), -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new Vitals(10, 20, 15, 1, List.of(), 0, -1));
    }

    @Test
    void inventoryStacksComeSortedBySlotAndDefaultToNone() {
        assertEquals(List.of(), new Inventory(Map.of("minecraft:dirt", 3), 35).stacks());
        Inventory inv = new Inventory(Map.of("minecraft:bread", 2, "minecraft:dirt", 3), 34, Map.of(),
                List.of(new Inventory.Stack(9, "minecraft:dirt", 3), new Inventory.Stack(1, "minecraft:bread", 2)));
        assertEquals(List.of(1, 9), inv.stacks().stream().map(Inventory.Stack::slot).toList());
        assertNull(inv.stacks().get(0).potion());
        assertEquals(List.of(), inv.stacks().get(0).effects());
    }

    @Test
    void entityVelocityIsNullUnlessReported() {
        Entity e = new Entity("u", "minecraft:zombie", 0, 0, 0, 0.6, 1.9, null, false, false);
        assertNull(e.velocity());
        assertNull(new Entity("u", "minecraft:zombie", 0, 0, 0, 0.6, 1.9, null, false, false, Set.of()).velocity());
        Entity moving = new Entity("u", "minecraft:zombie", 0, 0, 0, 0.6, 1.9, null, false, false, Set.of(),
                new Entity.Velocity(1, 0, -2));
        assertEquals(new Entity.Velocity(1, 0, -2), moving.velocity());
    }
}
