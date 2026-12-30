package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.EscapeOrder;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.combat.Profiles;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;

import java.util.List;
import java.util.Map;

/** The bridge op each body call becomes. */
public final class OpRequestTest {
    private static int checks;
    private static final Cell AT = new Cell(1, 64, -2);
    /** Every fight order carries what Profiles never engages, whoever built the order (nav, gather and the companion cannot see Profiles). */
    private static final String NEVER = "\"never_engage\":["
            + String.join(",", Profiles.neverEngagedTypes().stream().map(t -> "\"" + t + "\"").toList()) + "]";

    private static void is(JsonObject made, String expected) {
        checks++;
        if (!made.equals(JsonParser.parseString(expected))) throw new AssertionError("expected " + expected + " got " + made);
    }

    private static void refused(String fill, String reason) {
        checks++;
        try {
            BodyFill.slots(JsonParser.parseString(fill).getAsJsonObject());
        } catch (BodyActions.Fail fail) {
            if (fail.getMessage().equals(reason)) return;
            throw new AssertionError("expected " + reason + " got " + fail.getMessage());
        }
        throw new AssertionError("not refused: " + fill);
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

        var slots = List.of(new SlotItem(4, "minecraft:dirt", 64), new SlotItem(0, "minecraft:potion{\"minecraft:potion_contents\":{}}", 1));
        var fill = OpRequest.fill(AT, slots);
        is(fill, "{\"pos\":[1,64,-2],\"slots\":[{\"slot\":4,\"item\":\"minecraft:dirt\",\"count\":64},"
                + "{\"slot\":0,\"item\":\"minecraft:potion{\\\"minecraft:potion_contents\\\":{}}\",\"count\":1}]}");
        checks++;
        if (!BodyFill.slots(fill).equals(slots)) throw new AssertionError("the fill op reads " + BodyFill.slots(fill));
        is(OpRequest.fill(AT, List.of()), "{\"pos\":[1,64,-2],\"slots\":[]}"); // only a look
        var text = new SignText(null, new SignText.Side(List.of("Exit"), "red", false), true);
        checks++;
        if (!CellData.sign(OpRequest.write(AT, false, text).getAsJsonObject("text")).equals(text)) {
            throw new AssertionError("the write op reads " + OpRequest.write(AT, false, text));
        }
        var picture = new com.vulpine.mcb.core.item.Fixture("minecraft:painting", AT, "north", null, 0, "minecraft:orb", 0, java.util.Map.of(), java.util.List.of());
        if (!BodyFixture.read(OpRequest.furnish(picture).getAsJsonObject("fixture")).equals(picture)) throw new AssertionError("the furnish op reads " + OpRequest.furnish(picture));
        is(OpRequest.hatch(new com.vulpine.mcb.core.item.Animal("minecraft:sheep", AT.offset(0, 3, 0), "minecraft:red_dye"), AT),
                "{\"pos\":[1,64,-2],\"type\":\"minecraft:sheep\",\"item\":\"minecraft:red_dye\"}");
        is(OpRequest.write(AT, true, null), "{\"pos\":[1,64,-2],\"front\":true}"); // only a look
        refused("{\"slots\":[{\"slot\":-1,\"item\":\"minecraft:dirt\",\"count\":1}]}", "bad_slot");
        refused("{\"slots\":[{\"slot\":0,\"item\":\"minecraft:dirt\",\"count\":0}]}", "invalid_count");

        is(OpRequest.craft("minecraft:stick", 2, null), "{\"recipe\":\"minecraft:stick\",\"times\":2}");
        is(OpRequest.craft("minecraft:chest", 1, AT), "{\"recipe\":\"minecraft:chest\",\"times\":1,\"table\":[1,64,-2]}");
        is(OpRequest.craft("minecraft:stick", 1, null, Map.of("oak_planks", 2)),
                "{\"recipe\":\"minecraft:stick\",\"times\":1,\"uses\":[{\"item\":\"minecraft:oak_planks\",\"count\":2}]}");
        is(OpRequest.craft("minecraft:stick", 1, null, Map.of()), "{\"recipe\":\"minecraft:stick\",\"times\":1}");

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
                        + "\"tactic\":{\"style\":\"hunt\",\"crit\":true,\"sweep\":false,\"no_gaze\":false}," + NEVER + "}");
        is(OpRequest.fight(new FightOrder(null, null, new FightOrder.Tactic(FightOrder.Style.HIT_AND_BACK, false, true, 0, 0, "axe", true), 8, 4, 100)),
                "{\"radius\":8,\"floor\":4,\"max_ticks\":100,"
                        + "\"tactic\":{\"style\":\"hit_and_back\",\"crit\":false,\"sweep\":true,\"melee\":\"minecraft:axe\",\"no_gaze\":true}," + NEVER + "}");
        var snipe = OpRequest.fight(FightOrder.target("11111111-1111-1111-1111-111111111111", "bow", FightOrder.Tactic.snipe(0, 8)));
        is(snipe, "{\"entity\":\"11111111-1111-1111-1111-111111111111\",\"weapon\":\"minecraft:bow\",\"radius\":12,\"floor\":6,\"max_ticks\":600,"
                + "\"tactic\":{\"style\":\"snipe\",\"crit\":false,\"sweep\":true,\"keep\":[0.0,8.0],\"no_gaze\":false}," + NEVER + "}");
        // What the order says is what the op reads.
        var params = FightLogic.parse(snipe);
        var tactic = CombatLogic.parseTactic(snipe);
        checks++;
        if (!params.weapon().equals("minecraft:bow") || params.radius() != 12 || params.floor() != 6 || params.maxTicks() != 600
                || !tactic.equals(new CombatLogic.Tactic("snipe", false, true, 0, 8, null, false)))
            throw new AssertionError("the fight op reads " + params + " " + tactic);
        // The order carries Profiles' set, and the op reads exactly that: a guardian is on it, a creeper is not
        checks++;
        if (!params.neverEngage().equals(Profiles.neverEngagedTypes()) || !params.neverEngage().contains("minecraft:guardian")
                || params.neverEngage().contains("minecraft:creeper"))
            throw new AssertionError("the fight op reads never_engage " + params.neverEngage());
        // an ordered boss is let through: only that one type leaves the set, for that fight only
        checks++;
        var allowed = FightLogic.parse(OpRequest.fight(FightOrder.target("11111111-1111-1111-1111-111111111111", null,
                FightOrder.Tactic.MELEE).allowing("minecraft:wither"))).neverEngage();
        if (allowed.contains("minecraft:wither") || !allowed.contains("minecraft:ender_dragon") || !allowed.contains("minecraft:warden"))
            throw new AssertionError("an allowed wither leaves the never-engage set as " + allowed);
        // every kind of order carries it: a guard's, a hunt's, a player attack's
        var uuid = "11111111-1111-1111-1111-111111111111";
        for (var order : java.util.List.of(FightOrder.target(uuid, null, FightOrder.Tactic.MELEE),
                new FightOrder(null, null, FightOrder.Tactic.MELEE, 12, 6, 600),
                FightOrder.target(uuid, null, FightOrder.Tactic.hunt(false)).guarding(AT, 9).allowingPlayer())) {
            checks++;
            if (!FightLogic.parse(OpRequest.fight(order)).neverEngage().equals(Profiles.neverEngagedTypes()))
                throw new AssertionError("an order without the never-engage set: " + order);
        }
        for (var style : FightOrder.Style.values()) {
            checks++;
            var each = style == FightOrder.Style.SMASH ? FightOrder.Tactic.smash(FightOrder.Lift.WIND, null)
                    : new FightOrder.Tactic(style, false, false, 0, 0, null, false);
            CombatLogic.parseTactic(OpRequest.fight(FightOrder.target("u1", null, each)));
        }
        // A smash on a wind-charge launch names its lift and the finisher, and the op reads both back.
        var wind = OpRequest.fight(FightOrder.target("u1", "mace", FightOrder.Tactic.smash(FightOrder.Lift.WIND, "iron_sword")));
        is(wind, "{\"entity\":\"u1\",\"weapon\":\"minecraft:mace\",\"radius\":12,\"floor\":6,\"max_ticks\":600,"
                + "\"tactic\":{\"style\":\"smash\",\"crit\":false,\"sweep\":false,\"melee\":\"minecraft:iron_sword\","
                + "\"lift\":\"wind\",\"no_gaze\":false}," + NEVER + "}");
        var read = CombatLogic.parseTactic(wind);
        checks++;
        if (!read.style().equals("smash") || !"wind".equals(read.lift()) || !"minecraft:iron_sword".equals(read.melee()))
            throw new AssertionError("the op reads a wind smash as " + read);
        for (var lift : FightOrder.Lift.values()) {
            checks++;
            var back = CombatLogic.parseTactic(OpRequest.fight(FightOrder.target("u1", "mace", FightOrder.Tactic.smash(lift, null))));
            if (!lift.name().toLowerCase(java.util.Locale.ROOT).equals(back.lift())) throw new AssertionError(lift + " is read as " + back);
        }

        // A guard keeps to a post and may take a player; the old orders send neither.
        is(OpRequest.fight(FightOrder.target("u1", null, FightOrder.Tactic.hunt(false)).guarding(AT, 9).allowingPlayer()),
                "{\"entity\":\"u1\",\"radius\":12,\"floor\":6,\"max_ticks\":600,\"anchor\":[1,64,-2],\"leash\":9,\"allow_player\":true,"
                        + "\"tactic\":{\"style\":\"hunt\",\"crit\":false,\"sweep\":false,\"no_gaze\":false}," + NEVER + "}");

        // A pack's hunter is told who hunts with it, a kiter whom it runs from.
        var mate = "22222222-2222-2222-2222-222222222222";
        var grouped = FightLogic.parse(OpRequest.fight(FightOrder.target(uuid, null, FightOrder.Tactic.MELEE)
                .among(new FightOrder.Group(java.util.List.of(mate), java.util.List.of(uuid))).allowingPlayer()));
        checks++;
        if (!grouped.pack().equals(java.util.List.of(java.util.UUID.fromString(mate)))
                || !grouped.rivals().equals(java.util.List.of(java.util.UUID.fromString(uuid))))
            throw new AssertionError("the op reads the others as " + grouped.pack() + " and " + grouped.rivals());

        // Drink, throw, escape: what the Python bridge sent.
        is(OpRequest.drink("minecraft:healing"), "{\"potion\":\"minecraft:healing\"}");
        is(OpRequest.drink("milk"), "{\"potion\":\"milk\"}");
        is(OpRequest.throwPotion("minecraft:harming", Body.SPLASH_POTION, ThrowAt.SELF),
                "{\"potion\":\"minecraft:harming\",\"item\":\"minecraft:splash_potion\",\"at\":\"self\"}");
        is(OpRequest.throwPotion("minecraft:harming", Body.SPLASH_POTION, ThrowAt.entity("u1")),
                "{\"potion\":\"minecraft:harming\",\"item\":\"minecraft:splash_potion\",\"at\":{\"entity\":\"u1\"}}");
        is(OpRequest.throwPotion("minecraft:healing", "minecraft:lingering_potion", ThrowAt.point(1, 64, -2)),
                "{\"potion\":\"minecraft:healing\",\"item\":\"minecraft:lingering_potion\",\"at\":{\"position\":[1.0,64.0,-2.0]}}");
        is(OpRequest.escape(EscapeOrder.DEFAULT), "{\"radius\":24,\"clear\":16,\"max_ticks\":200}");
        is(OpRequest.escape(new EscapeOrder(10, 5, 50)), "{\"radius\":10,\"clear\":5,\"max_ticks\":50}");
        is(OpRequest.escape(EscapeOrder.PEARLED), "{\"radius\":24,\"clear\":16,\"max_ticks\":200,\"pearl\":true}");
        is(OpRequest.escape(EscapeOrder.GLIDED), "{\"radius\":24,\"clear\":16,\"max_ticks\":200,\"glide\":true}");

        is(OpRequest.item("minecraft:torch"), "{\"item\":\"minecraft:torch\"}");
        is(OpRequest.item(null), "{}");

        System.out.println("OpRequestTest ok (" + checks + " checks)");
    }
}
