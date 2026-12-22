package com.vulpine.mcb.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;
import org.junit.jupiter.api.Test;

class EntityHealthTest {
    @Test
    void healthIsUnknownUntilTheBodyReadsIt() {
        Entity e = new Entity("u", "minecraft:wither", 0, 64, 0, 0.9, 3.5, null, false, false);
        assertEquals(Entity.HEALTH_UNKNOWN, e.health());
    }

    @Test
    void healthIsAFractionOfMaximum() {
        Entity e = new Entity("u", "minecraft:wither", 0, 64, 0, 0.9, 3.5, null, false, false, Set.of(), null,
                Armor.NONE, 0.5);
        assertEquals(0.5, e.health());
    }
}
