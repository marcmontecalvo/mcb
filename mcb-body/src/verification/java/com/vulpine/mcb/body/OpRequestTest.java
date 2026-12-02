package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FightOrder;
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
        is(OpRequest.breakBlock(AT, Body.BARE_HAND), "{\"pos\":[1,64,-2],\"tool\":\"hand\"}"); // no item, no namespace
        is(OpRequest.placeBlock(AT, "minecraft:oak_log[axis=x]"),"{\"pos\":[1,64,-2],\"state\":\"minecraft:oak_log[axis=x]\"}");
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

        is(OpRequest.drop(Map.of("stone", 2, "minecraft:dirt", 5), AT),
                "{\"pos\":[1,64,-2],\"items\":[{\"item\":\"minecraft:dirt\",\"count\":5},{\"item\":\"minecraft:stone\",\"count\":2}]}");

        is(OpRequest.useEntity("u1", "shears"), "{\"entity\":\"u1\",\"item\":\"minecraft:shears\"}");
        is(OpRequest.useEntity("u1", null), "{\"entity\":\"u1\"}");
        is(OpRequest.fight(FightOrder.target("u1", "stone_sword", FightOrder.Tactic.hunt(true)).radius(16)),
                "{\"entity\":\"u1\",\"weapon\":\"minecraft:stone_sword\",\"radius\":16,\"floor\":6,\"max_ticks\":600,"
                        + "\"tactic\":{\"style\":\"hunt\",\"crit\":true,\"sweep\":false,\"no_gaze\":false}}");
        is(OpRequest.fight(new FightOrder(null, null, new FightOrder.Tactic(FightOrder.Style.HIT_AND_BACK, false, true, 0, 0, "axe", true), 8, 4, 100)),
                "{\"radius\":8,\"floor\":4,\"max_ticks\":100,"
                        + "\"tactic\":{\"style\":\"hit_and_back\",\"crit\":false,\"sweep\":true,\"melee\":\"minecraft:axe\",\"no_gaze\":true}}");
        var snipe = OpRequest.fight(FightOrder.target("11111111-1111-1111-1111-111111111111", "bow", FightOrder.Tactic.snipe(0, 8)));
        is(snipe, "{\"entity\":\"11111111-1111-1111-1111-111111111111\",\"weapon\":\"minecraft:bow\",\"radius\":12,\"floor\":6,\"max_ticks\":600,"
                + "\"tactic\":{\"style\":\"snipe\",\"crit\":false,\"sweep\":true,\"keep\":[0.0,8.0],\"no_gaze\":false}}");
        // What the order says is what the op reads.
        var params = FightLogic.parse(snipe);
        var tactic = CombatLogic.parseTactic(snipe);
        checks++;
        if (!params.weapon().equals("minecraft:bow") || params.radius() != 12 || params.floor() != 6 || params.maxTicks() != 600
                || !tactic.equals(new CombatLogic.Tactic("snipe", false, true, 0, 8, null, false)))
            throw new AssertionError("the fight op reads " + params + " " + tactic);
        for (var style : FightOrder.Style.values()) {
            checks++;
            CombatLogic.parseTactic(OpRequest.fight(FightOrder.target("u1", null, new FightOrder.Tactic(style, false, false, 0, 0, null, false))));
        }

        is(OpRequest.item("minecraft:torch"), "{\"item\":\"minecraft:torch\"}");
        is(OpRequest.item(null), "{}");

        System.out.println("OpRequestTest ok (" + checks + " checks)");
    }
}
