package com.vulpine.mcb.lab;

import com.google.gson.JsonParser;

/** Kit origin, stack lists and the natural session's goal height (scaffold challenges). */
public final class LabKitTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static void rejects(Runnable run, String reason) {
        try { run.run(); } catch (IllegalArgumentException e) { check(e.getMessage().equals(reason), reason + " got " + e.getMessage()); return; }
        throw new AssertionError("accepted, expected " + reason);
    }

    public static void main(String[] args) {
        var plain = JsonParser.parseString("{}").getAsJsonObject();
        check(java.util.Arrays.equals(LabKit.origin(plain, 1, 2, 3), new int[]{1, 2, 3}), "no at: the body's feet");
        var at = JsonParser.parseString("{\"at\":[990,80,988]}").getAsJsonObject();
        check(java.util.Arrays.equals(LabKit.origin(at, 1, 2, 3), new int[]{990, 80, 988}), "at: a fixed origin");
        rejects(() -> LabKit.origin(JsonParser.parseString("{\"at\":[1,2]}").getAsJsonObject(), 0, 0, 0), "invalid_at");
        check(!LabKit.home(plain) && !LabKit.home(at), "no home: the subject stays where it is");
        check(LabKit.home(JsonParser.parseString("{\"at\":[1,2,3],\"home\":true}").getAsJsonObject()), "home with at");
        rejects(() -> LabKit.home(JsonParser.parseString("{\"home\":true}").getAsJsonObject()), "home_needs_at");
        check(!LabKit.bare(plain) && LabKit.bare(JsonParser.parseString("{\"bare\":true}").getAsJsonObject()), "bare is opt in");
        check(LabKit.randomTicks(plain) == null, "no random_ticks: the world's own pace");
        check(LabKit.randomTicks(JsonParser.parseString("{\"random_ticks\":3000}").getAsJsonObject()) == 3000, "random_ticks kept");
        rejects(() -> LabKit.randomTicks(JsonParser.parseString("{\"random_ticks\":-1}").getAsJsonObject()), "invalid_random_ticks");
        rejects(() -> LabKit.randomTicks(JsonParser.parseString("{\"random_ticks\":4097}").getAsJsonObject()), "invalid_random_ticks");
        check(LabKit.held(plain) == null, "empty hands");
        check(LabKit.held(JsonParser.parseString("{\"held\":\"minecraft:bow\"}").getAsJsonObject()).equals("minecraft:bow"), "a bow in hand");
        rejects(() -> LabKit.held(JsonParser.parseString("{\"held\":\"\"}").getAsJsonObject()), "unknown_item");
        check(LabKit.rain(plain) == null, "no rain: the weather stays");
        check(LabKit.rain(JsonParser.parseString("{\"rain\":true}").getAsJsonObject()), "rain on");
        check(!LabKit.rain(JsonParser.parseString("{\"rain\":false}").getAsJsonObject()), "rain off");
        var probes = LabKit.probeOffsets(JsonParser.parseString("[[1,-10,2],[0,3,-5]]").getAsJsonArray());
        check(probes.size() == 2 && probes.get(0)[1] == -10 && probes.get(1)[2] == -5, "probe offsets in order");
        rejects(() -> LabKit.probeOffsets(JsonParser.parseString("[[1,2]]").getAsJsonArray()), "invalid_probe");
        rejects(() -> LabKit.probeOffsets(JsonParser.parseString("[[99,0,0]]").getAsJsonArray()), "invalid_probe");
        var probesOver = new com.google.gson.JsonArray();
        for (int i = 0; i < 2049; i++) probesOver.add(JsonParser.parseString("[0,0,0]"));
        rejects(() -> LabKit.probeOffsets(probesOver), "too_many_probes");

        var stacks = LabKit.stackSpecs(JsonParser.parseString(
                "[{\"item\":\"minecraft:scaffolding\",\"count\":32},{\"item\":\"minecraft:iron_pickaxe\",\"count\":1}]").getAsJsonArray());
        check(stacks.size() == 2 && stacks.get(0).getKey().equals("minecraft:scaffolding") && stacks.get(0).getValue() == 32, "stacks in order");
        rejects(() -> LabKit.stackSpecs(JsonParser.parseString("[{\"item\":\"minecraft:dirt\",\"count\":0}]").getAsJsonArray()), "invalid_count");
        rejects(() -> LabKit.stackSpecs(JsonParser.parseString("[{\"item\":\"\",\"count\":1}]").getAsJsonArray()), "unknown_item");
        var many = new StringBuilder("[");
        for (int i = 0; i < 65; i++) many.append(i == 0 ? "" : ",").append("{\"item\":\"minecraft:dirt\",\"count\":1}");
        rejects(() -> LabKit.stackSpecs(JsonParser.parseString(many + "]").getAsJsonArray()), "too_many_stacks");

        var flights = LabKit.flightDurations(JsonParser.parseString(
                "[{\"item\":\"minecraft:dirt\",\"count\":1},{\"item\":\"minecraft:firework_rocket\",\"count\":8,\"flight\":3}]").getAsJsonArray());
        check(flights.equals(java.util.List.of(0, 3)), "flight: absent is 0, given kept, in stack order");
        rejects(() -> LabKit.flightDurations(JsonParser.parseString("[{\"item\":\"minecraft:firework_rocket\",\"count\":1,\"flight\":128}]").getAsJsonArray()), "invalid_flight");
        rejects(() -> LabKit.flightDurations(JsonParser.parseString("[{\"item\":\"minecraft:firework_rocket\",\"count\":1,\"flight\":-1}]").getAsJsonArray()), "invalid_flight");

        var worn = LabKit.equipSpecs(JsonParser.parseString(
                "[{\"slot\":\"feet\",\"item\":\"minecraft:leather_boots\"},{\"slot\":\"head\",\"item\":\"minecraft:iron_helmet\"}]").getAsJsonArray());
        check(worn.size() == 2 && worn.get(0).slot().equals("feet") && worn.get(0).item().equals("minecraft:leather_boots"), "equip in order");
        var charmed = LabKit.equipSpecs(JsonParser.parseString("[{\"slot\":\"feet\",\"item\":\"minecraft:diamond_boots\",\"enchantments\":{\"minecraft:soul_speed\":3}}]").getAsJsonArray());
        check(charmed.get(0).enchantments().equals(java.util.Map.of("minecraft:soul_speed", 3)), "enchanted equip");
        check(worn.get(0).enchantments().isEmpty(), "plain equip");
        rejects(() -> LabKit.equipSpecs(JsonParser.parseString("[{\"slot\":\"feet\",\"item\":\"minecraft:diamond_boots\",\"enchantments\":{\"minecraft:soul_speed\":0}}]").getAsJsonArray()), "invalid_level");
        rejects(() -> LabKit.equipSpecs(JsonParser.parseString("[{\"slot\":\"feet\",\"item\":\"minecraft:diamond_boots\",\"enchantments\":{\"\":1}}]").getAsJsonArray()), "unknown_enchantment");
        rejects(() -> LabKit.equipSpecs(JsonParser.parseString("[{\"slot\":\"tail\",\"item\":\"minecraft:dirt\"}]").getAsJsonArray()), "invalid_slot");
        rejects(() -> LabKit.equipSpecs(JsonParser.parseString("[{\"slot\":\"feet\",\"item\":\"\"}]").getAsJsonArray()), "unknown_item");
        rejects(() -> LabKit.equipSpecs(JsonParser.parseString("[{\"slot\":\"feet\",\"item\":\"minecraft:dirt\"},{\"slot\":\"feet\",\"item\":\"minecraft:dirt\"}]").getAsJsonArray()), "duplicate_slot");
        var effects = LabKit.effectSpecs(JsonParser.parseString(
                "[{\"effect\":\"minecraft:speed\",\"amplifier\":1,\"ticks\":600},{\"effect\":\"minecraft:slow_falling\"}]").getAsJsonArray());
        check(effects.size() == 2 && effects.get(0).amplifier() == 1 && effects.get(0).ticks() == 600, "effect kept");
        check(effects.get(1).amplifier() == 0 && effects.get(1).ticks() == LabKit.DEFAULT_EFFECT_TICKS, "effect defaults");
        rejects(() -> LabKit.effectSpecs(JsonParser.parseString("[{\"effect\":\"\"}]").getAsJsonArray()), "unknown_effect");
        rejects(() -> LabKit.effectSpecs(JsonParser.parseString("[{\"effect\":\"minecraft:speed\",\"amplifier\":300}]").getAsJsonArray()), "invalid_amplifier");
        rejects(() -> LabKit.effectSpecs(JsonParser.parseString("[{\"effect\":\"minecraft:speed\",\"ticks\":0}]").getAsJsonArray()), "invalid_ticks");

        check(NaturalRun.goalDy(plain) == null, "no goal_dy: the default height and no ground rule");
        check(NaturalRun.goalDy(JsonParser.parseString("{\"goal_dy\":0.5}").getAsJsonObject()) == 0.5, "goal_dy kept");
        rejects(() -> NaturalRun.goalDy(JsonParser.parseString("{\"goal_dy\":0.1}").getAsJsonObject()), "natural_goal_dy");
        rejects(() -> NaturalRun.goalDy(JsonParser.parseString("{\"goal_dy\":5}").getAsJsonObject()), "natural_goal_dy");
        System.out.println("LabKitTest ok");
    }
}
