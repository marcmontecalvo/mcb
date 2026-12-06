package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TracedBodyTest {
    final ScriptedBody inner = new ScriptedBody("b1");
    final List<Action> walks = new ArrayList<>();
    final TracedBody body = new TracedBody(inner, walks::add);

    @Test
    void everyWalkIsHandedOnAsTheBodyReturnedIt() {
        Action walk = body.goTo(Goal.standOn(new Cell(1, 64, 1)));
        assertSame(inner.last(), walk);
        assertEquals(List.of(walk), walks);
        body.breakBlock(new Cell(2, 64, 2));
        assertEquals(1, walks.size(), "only walks are traced");
    }

    @Test
    void everythingElseReachesTheBodyUnchanged() {
        Cell c = new Cell(3, 64, 3);
        assertEquals("b1", body.id());
        assertSame(inner.pose(), body.pose());
        assertSame(inner.inventory(), body.inventory());
        assertSame(inner.vitals(), body.vitals());
        body.placeBlock(c, "minecraft:dirt");
        assertTrue(body.busy());
        body.cancel();
        assertEquals(Action.Status.FAILED, inner.last().status(), "cancel reaches the body");
        assertFalse(body.redirect(null), "nothing running to redirect");
        body.useBlock(c, null);
        body.container(c, Body.ContainerOp.PEEK, Map.of());
        body.craft("minecraft:oak_planks", 1, null);
        body.equip("minecraft:stone_pickaxe");
        body.useEntity("e1", null);
        body.drop(Map.of("minecraft:dirt", 1), c);
        body.eat("minecraft:bread");
        body.furnace(c, null);
        body.fight(null);
        assertEquals(List.of("placeBlock", "useBlock", "container", "craft", "equip", "useEntity", "drop", "eat",
            "furnace", "fight"), inner.calls().stream().map(ScriptedBody.Call::op).toList());
        assertEquals(inner.toString(), body.toString());
    }
}
