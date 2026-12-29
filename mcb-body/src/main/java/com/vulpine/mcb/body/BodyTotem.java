package com.vulpine.mcb.body;

import java.util.function.Predicate;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

/** Holds a carried totem while the body could die, the shield otherwise (TotemLogic decides). One per body, every tick. */
final class BodyTotem {
    private boolean ours;

    /** Swaps as a player's inventory click does; the item put up, or null when nothing changed. */
    String tick(ServerPlayer player) {
        var held = player.getOffhandItem();
        var off = held.isEmpty() ? TotemLogic.Off.EMPTY : isTotem(held) ? TotemLogic.Off.TOTEM
                : isShield(held) ? TotemLogic.Off.SHIELD : TotemLogic.Off.OTHER;
        if (off == TotemLogic.Off.SHIELD) ours = false;
        if (off == TotemLogic.Off.OTHER) return null;
        int totem = find(player, BodyTotem::isTotem);
        if (totem < 0 && !ours) return null;
        int shield = find(player, BodyTotem::isShield);
        var act = TotemLogic.act(off, ours, totem >= 0, shield >= 0, player.getHealth() + player.getAbsorptionAmount(),
                TotemLogic.danger(through(player, (float) TotemLogic.HEAVY)));
        if (act == TotemLogic.Act.NONE) return null;
        int from = act == TotemLogic.Act.TOTEM ? totem : shield;
        if (player.isUsingItem() && player.getUsedItemHand() == InteractionHand.OFF_HAND) player.stopUsingItem();
        var up = player.getInventory().getItem(from).copy();
        player.getInventory().setItem(from, held.copy());
        player.setItemSlot(EquipmentSlot.OFFHAND, up);
        player.containerMenu.broadcastChanges();
        ours = act == TotemLogic.Act.TOTEM;
        return BodyGear.id(up);
    }

    private static int find(ServerPlayer player, Predicate<ItemStack> wanted) {
        var bag = player.getInventory();
        for (int i = 0; i < 36; i++) if (wanted.test(bag.getItem(i))) return i;
        return -1;
    }

    private static boolean isTotem(ItemStack stack) { return !stack.isEmpty() && stack.has(DataComponents.DEATH_PROTECTION); }

    private static boolean isShield(ItemStack stack) { return !stack.isEmpty() && stack.has(DataComponents.BLOCKS_ATTACKS); }

    /** The share of a mob's blow of `raw` that armor and its enchantments let through to the body. */
    static double through(ServerPlayer player, float raw) {
        var source = player.level().damageSources().generic();
        float worn = net.minecraft.world.damagesource.CombatRules.getDamageAfterAbsorb(player, raw, source, player.getArmorValue(),
                (float) player.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
        return net.minecraft.world.damagesource.CombatRules.getDamageAfterMagicAbsorb(worn,
                EnchantmentHelper.getDamageProtection(player.level(), player, source)) / raw;
    }
}
