package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HandoffsTest {
    private static final String BREAD = "minecraft:bread", STONE = "minecraft:stone";

    private final List<Drop> ground = new ArrayList<>();
    private final DropView raw = new DropView() {
        @Override public List<Drop> near(double x, double y, double z, double radius) {
            return ground.stream().filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= radius).toList();
        }

        @Override public int despawnTicks() { return 1234; }
    };
    private final Handoffs registry = new Handoffs();

    private static Drop at(String uuid, String item, double x) {
        return new Drop(uuid, item, 1, x, 64, 0.5);
    }

    @Test
    void holdsWhatOfTheItemsLiesNearTheThrowAndWasNotThereBefore() {
        ground.add(at("old", BREAD, 2.5));
        var r = registry.reserve("t", "r", Set.of(BREAD), 0.5, 64, 0.5, raw, 100);
        ground.add(at("new", BREAD, 3.5));
        ground.add(at("other", STONE, 3.5));
        ground.add(at("far", BREAD, 60));
        assertTrue(registry.reserved(at("new", BREAD, 3.5)));
        assertFalse(registry.reserved(ground.get(0)), "it lay there before");
        assertFalse(registry.reserved(at("other", STONE, 3.5)), "another item");
        assertFalse(registry.reserved(at("far", BREAD, 60)), "too far to be the throw");
        assertEquals(List.of("new"), registry.lying(r, raw).stream().map(Drop::uuid).toList());
    }

    @Test
    void anItemWithDataLiesAboutUnderItsId() {
        var r = registry.reserve("t", "r", Set.of(BREAD + "{\"minecraft:custom_name\":\"Loaf\"}"), 0.5, 64, 0.5, raw, 100);
        ground.add(at("new", BREAD, 3.5));
        assertEquals(List.of("new"), registry.lying(r, raw).stream().map(Drop::uuid).toList());
    }

    @Test
    void hidesWhatIsReservedFromWhoeverLooksAndHandsItBackToTheHandoff() {
        ground.add(at("a", BREAD, 3.5));
        var hidden = registry.hide(raw);
        assertEquals(1, hidden.near(0, 64, 0, 20).size());
        registry.reserve("t", "r", Set.of(BREAD), 0.5, 64, 0.5, new DropView() {
            @Override public List<Drop> near(double x, double y, double z, double radius) { return List.of(); }
        }, 100);
        assertEquals(List.of(), hidden.near(0, 64, 0, 20));
        assertEquals(1234, hidden.despawnTicks());
        assertSame(raw, hidden.withReserved());
        assertSame(raw, raw.withReserved());
    }

    @Test
    void releasingGivesItBackAndTwiceIsHarmless() {
        var r = registry.reserve("t", "r", Set.of(BREAD), 0.5, 64, 0.5, raw, 100);
        ground.add(at("a", BREAD, 3.5));
        assertEquals(List.of(r), registry.live());
        registry.release(r);
        registry.release(r);
        assertEquals(List.of(), registry.live());
        assertFalse(registry.reserved(ground.getFirst()));
    }

    @Test
    void lapsesPastItsTickAndNotBefore() {
        var a = registry.reserve("t", "r", Set.of(BREAD), 0.5, 64, 0.5, raw, 10);
        var b = registry.reserve("t2", "r2", Set.of(STONE), 0.5, 64, 0.5, raw, 20);
        registry.expire(10);
        assertEquals(List.of(a, b), registry.live());
        registry.expire(11);
        assertEquals(List.of(b), registry.live());
        registry.expire(21);
        assertEquals(List.of(), registry.live());
    }

    @Test
    void severalHandoffsHoldTheirOwnItemsAtOnce() {
        registry.reserve("t", "r", Set.of(BREAD), 0.5, 64, 0.5, raw, 100);
        registry.reserve("t2", "r2", Set.of(STONE), 20.5, 64, 0.5, raw, 100);
        ground.add(at("b", BREAD, 3.5));
        ground.add(at("s", STONE, 22.5));
        ground.add(at("s2", STONE, 3.5));
        assertEquals(List.of("s2"), registry.hide(raw).near(10, 64, 0.5, 30).stream().map(Drop::uuid).toList());
    }
}
