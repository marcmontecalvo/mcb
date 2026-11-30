package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.world.Cell;

import java.util.Map;

/** The bridge op each body call becomes. */
public final class OpRequestTest {
    private static int checks;
    private static final Cell AT = new Cell(1, 64, -2);

    private static void is(JsonObject made, String expected) {
        checks++;
        if (!made.equals(JsonParser.parseString(expected))) throw new AssertionError("expected " + expected + " got " + made);
    }

    public static void main(String[] args) {
        is(OpRequest.breakBlock(AT, null), "{\"pos\":[1,64,-2]}");
        is(OpRequest.breakBlock(AT, "iron_pickaxe"), "{\"pos\":[1,64,-2],\"tool\":\"minecraft:iron_pickaxe\"}");
        is(OpRequest.placeBlock(AT, "minecraft:oak_log[axis=x]"), "{\"pos\":[1,64,-2],\"state\":\"minecraft:oak_log[axis=x]\"}");
        is(OpRequest.useBlock(AT, null), "{\"pos\":[1,64,-2]}");
        is(OpRequest.useBlock(AT, "minecraft:bone_meal"), "{\"pos\":[1,64,-2],\"item\":\"minecraft:bone_meal\"}");

        is(OpRequest.container(AT, Body.ContainerOp.PEEK, Map.of("minecraft:dirt", 1)), "{\"pos\":[1,64,-2],\"action\":\"peek\"}");
        is(OpRequest.container(AT, Body.ContainerOp.DEPOSIT, Map.of()), "{\"pos\":[1,64,-2],\"action\":\"deposit\"}");
        is(OpRequest.container(AT, Body.ContainerOp.WITHDRAW, Map.of("minecraft:stone", 2, "minecraft:dirt", 5)),
                "{\"pos\":[1,64,-2],\"action\":\"withdraw\",\"items\":[{\"item\":\"minecraft:dirt\",\"count\":5},{\"item\":\"minecraft:stone\",\"count\":2}]}");

        is(OpRequest.craft("minecraft:stick", 2, null), "{\"recipe\":\"minecraft:stick\",\"times\":2}");
        is(OpRequest.craft("minecraft:chest", 1, AT), "{\"recipe\":\"minecraft:chest\",\"times\":1,\"table\":[1,64,-2]}");

        is(OpRequest.furnace(AT, FurnaceOrder.peek()), "{\"pos\":[1,64,-2],\"action\":\"peek\"}");
        is(OpRequest.furnace(AT, FurnaceOrder.load("raw_iron", 8)),
                "{\"pos\":[1,64,-2],\"action\":\"load\",\"input\":\"minecraft:raw_iron\",\"count\":8}");
        is(OpRequest.furnace(AT, FurnaceOrder.fuel("minecraft:coal", 2)),
                "{\"pos\":[1,64,-2],\"action\":\"load\",\"fuel\":\"minecraft:coal\",\"fuel_count\":2}");
        is(OpRequest.furnace(AT, FurnaceOrder.take()), "{\"pos\":[1,64,-2],\"action\":\"collect\"}");

        is(OpRequest.item("minecraft:torch"), "{\"item\":\"minecraft:torch\"}");
        is(OpRequest.item(null), "{}");

        System.out.println("OpRequestTest ok (" + checks + " checks)");
    }
}
