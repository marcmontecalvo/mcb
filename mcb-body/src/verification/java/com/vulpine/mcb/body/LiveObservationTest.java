package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.Entity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the live body reads of the observation's rows: an inventory row's potion and effects, an effect's wire row, a velocity. */
public final class LiveObservationTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) {
        // the wire's effect rows: {id, amplifier, duration}, duration -1 for infinite
        var rows = List.<Map<String, Object>>of(
                Map.of("id", "minecraft:instant_health", "amplifier", 1, "duration", 1),
                Map.of("id", "minecraft:regeneration", "amplifier", 0, "duration", -1));
        var effects = LiveBody.effects(rows);
        check(effects.size() == 2, "both effects read");
        check(effects.get(0).equals(new Vitals.Effect("minecraft:instant_health", 1, 1)), "instant health read");
        check(effects.get(1).ticksLeft() == -1 && effects.get(1).lasts(100000), "an infinite effect lasts");

        // an inventory row as BodyPotion.describe writes it
        var row = new LinkedHashMap<String, Object>();
        row.put("potion", "minecraft:strong_healing");
        row.put("effects", rows);
        Inventory.Stack potion = LiveBody.stack(7, "minecraft:splash_potion", 3, row);
        check(potion.slot() == 7 && potion.count() == 3, "slot and count kept");
        check("minecraft:strong_healing".equals(potion.potion()), "potion id read");
        check(potion.effects().equals(effects), "its effects read");

        // a food row has neither
        Inventory.Stack bread = LiveBody.stack(2, "minecraft:bread", 12, new LinkedHashMap<>());
        check(bread.potion() == null && bread.effects().isEmpty(), "a plain stack carries no potion");

        // a potion naming no potion (custom effects only) has the effects, no id
        var custom = new LinkedHashMap<String, Object>();
        custom.put("effects", rows.subList(0, 1));
        Inventory.Stack odd = LiveBody.stack(0, "minecraft:potion", 1, custom);
        check(odd.potion() == null && odd.effects().size() == 1, "effects without a potion id");

        // an enchanted row, as BodyEnchantments.describe writes it: id to level
        var loyal = new LinkedHashMap<String, Object>();
        loyal.put("enchantments", new java.util.TreeMap<>(Map.of("minecraft:loyalty", 3, "minecraft:unbreaking", 2)));
        Inventory.Stack trident = LiveBody.stack(1, "minecraft:trident", 1, loyal);
        check(trident.enchantments().equals(Map.of("minecraft:loyalty", 3, "minecraft:unbreaking", 2)), "enchantments read");
        check(bread.enchantments().isEmpty() && potion.enchantments().isEmpty(), "a stack that is not enchanted carries none");

        // the same through the wire's JSON numbers (a Long or Double level) and a real item stack
        var wire = new LinkedHashMap<String, Object>();
        wire.put("enchantments", Map.of("minecraft:loyalty", 3L));
        check(LiveBody.stack(1, "minecraft:trident", 1, wire).enchantments().equals(Map.of("minecraft:loyalty", 3)), "a long level read");

        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var world = net.minecraft.data.registries.VanillaRegistries.createWorldLookup();
        // an item's default components are bound when a server loads its data: do that, as a stack cannot be made before
        net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(world)
                .forEach(net.minecraft.core.component.DataComponentInitializers.PendingComponents::apply);
        var enchantments = world.lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        var tridentStack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.TRIDENT);
        var plainRow = new LinkedHashMap<String, Object>();
        BodyEnchantments.describe(tridentStack, plainRow);
        check(!plainRow.containsKey("enchantments"), "a plain trident's row names no enchantments");
        tridentStack.enchant(enchantments.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.LOYALTY), 3);
        tridentStack.enchant(enchantments.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING), 2);
        var loyalRow = new LinkedHashMap<String, Object>();
        BodyEnchantments.describe(tridentStack, loyalRow);
        check(LiveBody.stack(4, "minecraft:trident", 1, loyalRow).enchantments()
                .equals(Map.of("minecraft:loyalty", 3, "minecraft:unbreaking", 2)), "a real Loyalty trident's row reads back");

        // still and flowing fluid are one fluid type to the game since 26.4; the planners tell them apart by name
        var wet = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
        var hot = net.minecraft.world.level.block.Blocks.LAVA.defaultBlockState();
        var level = net.minecraft.world.level.block.LiquidBlock.LEVEL;
        check(PolicySensor.fluid(wet.getFluidState()).equals("minecraft:water"), "a water source is still");
        check(PolicySensor.fluid(wet.setValue(level, 3).getFluidState()).equals("minecraft:flowing_water"), "water with a level flows");
        check(PolicySensor.fluid(wet.setValue(level, 8).getFluidState()).equals("minecraft:flowing_water"), "falling water flows");
        check(PolicySensor.fluid(hot.getFluidState()).equals("minecraft:lava"), "a lava source is still");
        check(PolicySensor.fluid(hot.setValue(level, 2).getFluidState()).equals("minecraft:flowing_lava"), "lava with a level flows");
        check(PolicySensor.fluid(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState().getFluidState()).equals("minecraft:empty"), "a dry block has none");

        // a mob's movement: blocks a tick to blocks a second
        Entity.Velocity v = LiveEntities.perSecond(new net.minecraft.world.phys.Vec3(0.1, -0.05, 0.25));
        check(Math.abs(v.x() - 2.0) < 1e-9 && Math.abs(v.y() + 1.0) < 1e-9 && Math.abs(v.z() - 5.0) < 1e-9, "velocity per second");

        // item remaining lifetime from MC ItemEntity.age and server despawn setting
        check(LiveEntities.remainingTicks(0, DropView.VANILLA_DESPAWN) == 6000, "fresh vanilla drop");
        check(LiveEntities.remainingTicks(4800, DropView.VANILLA_DESPAWN) == 1200, "pre-aged drop");
        check(LiveEntities.remainingTicks(-6000, DropView.VANILLA_DESPAWN) == 12000, "extended lifetime drop");
        check(LiveEntities.remainingTicks(Short.MIN_VALUE, DropView.VANILLA_DESPAWN) == Drop.UNLIMITED_LIFETIME, "infinite age drop");
        check(LiveEntities.remainingTicks(100, DropView.NEVER_DESPAWN) == Drop.UNLIMITED_LIFETIME, "never-despawn server");
        check(LiveEntities.remainingTicks(500, 1200) == 700, "custom 1-min server despawn");

        // an item entity floating in water is seen floating: settled for the hand-off, though not on the ground
        Drop pond = LiveEntities.seen("u", "minecraft:dirt", 1, -16.1, 62.7, 64.8, false, 10, DropView.VANILLA_DESPAWN, true);
        check(pond.inWater() && !pond.onGround() && pond.settled(), "a floating item reads as in water");
        check(pond.ticksLeft() == 5990, "and keeps its lifetime");
        Drop falling = LiveEntities.seen("u", "minecraft:dirt", 1, 0, 70, 0, false, 0, DropView.VANILLA_DESPAWN, false);
        check(!falling.inWater() && !falling.settled(), "a falling item is not settled");

        System.out.println("LiveObservationTest ok (" + checks + " checks)");
    }
}
