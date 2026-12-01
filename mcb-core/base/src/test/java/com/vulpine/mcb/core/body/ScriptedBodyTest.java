package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScriptedBodyTest {
    private static final Cell C = new Cell(0, 64, 0);

    @Test
    void aScriptCanSettleActionsAndUpdateTheFixture() {
        ScriptedBody body = new ScriptedBody("a");
        body.onCall(call -> {
            if (call.op().equals("equip")) call.handle().fail("missing_item", "");
            else {
                body.pose(new Pose(2.5, 64, .5, 0, 0, true));
                call.handle().done("walked");
            }
        });
        assertEquals(Action.Status.DONE, body.goTo(Goal.standOn(C.offset(2, 0, 0))).status());
        assertEquals(C.offset(2, 0, 0), body.pose().cell());
        assertEquals("missing_item", body.equip("minecraft:stick").reason());
        assertFalse(body.busy());
    }

    @Test
    void aFailedTransferRetainsTheCountsThatMoved() {
        ActionHandle action = new ActionHandle();
        action.transfer("inventory_full", "", Map.of("minecraft:dirt", 4), Map.of("minecraft:dirt", 2));
        assertEquals(Action.Status.FAILED, action.status());
        assertEquals(Map.of("minecraft:dirt", 2), action.moved());
        assertTrue(action.items().isEmpty());
    }

    @Test
    void recordsEveryActionAndIsBusyWhileOneRuns() {
        ScriptedBody body = new ScriptedBody("a");
        assertEquals("a", body.id());
        assertFalse(body.busy());
        Action place = body.placeBlock(C, "minecraft:stone");
        assertTrue(body.busy());
        body.last().done("placed");
        assertFalse(body.busy());
        assertEquals(Action.Status.DONE, place.status());
        Action walk = body.goTo(Goal.reachToBreak(C));
        Action refused = body.breakBlock(C);
        assertEquals("busy", refused.reason());
        assertEquals(Action.Status.RUNNING, walk.status());
        assertTrue(body.busy());
        body.useBlock(C, "minecraft:flint_and_steel");
        body.container(C, Body.ContainerOp.PEEK, Map.of());
        body.craft("minecraft:oak_planks", 2, null);
        body.equip("minecraft:stone_pickaxe");
        body.eat();
        assertEquals(List.of("placeBlock", "goTo", "breakBlock", "useBlock", "container", "craft", "equip", "eat"),
            body.calls().stream().map(ScriptedBody.Call::op).toList());
        assertEquals(List.of(C, "minecraft:stone"), body.calls().get(0).args());
    }

    @Test
    void cancelFailsTheRunningAction() {
        ScriptedBody body = new ScriptedBody("a");
        Action a = body.breakBlock(C);
        body.cancel();
        assertEquals(Action.Status.FAILED, a.status());
        assertEquals("cancelled", a.reason());
        body.cancel(); // nothing running: no effect
        assertFalse(body.busy());
    }

    @Test
    void poseAndInventoryAreSettable() {
        ScriptedBody body = new ScriptedBody("a");
        assertEquals(new Pose(0.5, 64, 0.5, 0, 0, true), body.pose());
        assertEquals(Inventory.empty(36), body.inventory());
        body.pose(new Pose(3, 70, 3, 0, 0, false)).inventory(new Inventory(Map.of("minecraft:dirt", 1), 35));
        assertEquals(70, body.pose().y());
        assertEquals(1, body.inventory().count("minecraft:dirt"));
    }
}
