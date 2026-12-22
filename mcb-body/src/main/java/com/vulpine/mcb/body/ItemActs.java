package com.vulpine.mcb.body;

import com.vulpine.mcb.body.mixin.RocketLifetimeAccessor;
import com.vulpine.mcb.body.mixin.WindChargeInvoker;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.SimpleExplosionDamageCalculator;
import net.minecraft.world.phys.Vec3;

/**
 * What a recorded script's {@code act} does to the live body: the same item actions the simulator replays
 * (docs/MOVEMENT_RULES.md, script format), done server side so each has its exact numbers. A plain use click could not place a
 * burst, fix a rocket's life or charge a trident.
 */
final class ItemActs {
    /** {@code name[:number,...]}, with the fewest and most numbers each takes. */
    enum Kind {
        WIND_CHARGE(0, 0), ENDER_PEARL(0, 0), WIND_BURST(3, 3), ROCKET(1, 1), RIPTIDE(1, 1), KNOCKBACK(3, 4), EXPLOSION(5, 6), LUNGE(1, 1), SMASH(0, 0);

        private final int fewest;
        private final int most;

        Kind(int fewest, int most) { this.fewest = fewest; this.most = most; }
    }

    record Act(Kind kind, double[] args) {
        double arg(int index, double otherwise) { return index < args.length ? args[index] : otherwise; }
    }

    private ItemActs() {}

    static Act parse(String text) {
        try {
            int colon = text.indexOf(':');
            var kind = Kind.valueOf((colon < 0 ? text : text.substring(0, colon)).toUpperCase(Locale.ROOT));
            var parts = colon < 0 ? new String[0] : text.substring(colon + 1).split(",");
            if (parts.length < kind.fewest || parts.length > kind.most) throw new BodyActions.Fail("bad_act: " + text);
            var args = new double[parts.length];
            for (int i = 0; i < parts.length; i++) args[i] = Double.parseDouble(parts[i].trim());
            return new Act(kind, args);
        } catch (IllegalArgumentException error) {
            throw new BodyActions.Fail("bad_act: " + text);
        }
    }

    static void perform(ServerPlayer player, Act act) {
        var level = player.level();
        var a = act.args();
        switch (act.kind()) {
            case WIND_CHARGE -> {
                var charge = new WindCharge(player, level, player.getX(), player.getEyeY(), player.getZ());
                charge.shootFromRotation(player, player.getXRot(), player.getYRot(), 0f, 1.5f, 0f);
                // The throw adds what the client last reported; a Carpet body reports nothing, so add what it really moved.
                var moved = player.position().subtract(player.xo, player.yo, player.zo).subtract(player.getKnownMovement());
                charge.addDeltaMovement(player.onGround() ? new Vec3(moved.x, 0, moved.z) : moved);
                level.addFreshEntity(charge);
            }
            case ENDER_PEARL -> {
                var pearl = new ThrownEnderpearl(level, player, new ItemStack(Items.ENDER_PEARL));
                pearl.shootFromRotation(player, player.getXRot(), player.getYRot(), 0f, 1.5f, 0f);
                var moved = player.position().subtract(player.xo, player.yo, player.zo).subtract(player.getKnownMovement());
                pearl.addDeltaMovement(player.onGround() ? new Vec3(moved.x, 0, moved.z) : moved);
                level.addFreshEntity(pearl);
            }
            case WIND_BURST -> {
                // Through a real wind charge: only that source forgives the fall the burst lifts a player out of.
                var at = new Vec3(a[0], a[1], a[2]);
                var charge = new WindCharge(player, level, at.x, at.y, at.z);
                ((WindChargeInvoker) charge).mcbbody$explode(at);
                charge.discard();
            }
            case ROCKET -> {
                var rocket = new FireworkRocketEntity(level, new ItemStack(Items.FIREWORK_ROCKET), player);
                ((RocketLifetimeAccessor) rocket).mcbbody$setLifetime((int) a[0]);
                level.addFreshEntity(rocket);
            }
            case RIPTIDE -> {
                var trident = new ItemStack(Items.TRIDENT);
                trident.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                        .getOrThrow(Enchantments.RIPTIDE), (int) a[0]);
                // Ten ticks of charge is the least a throw takes.
                if (!trident.getItem().releaseUsing(trident, level, player, trident.getUseDuration(player) - 10)) {
                    throw new BodyActions.Fail("riptide_refused");
                }
            }
            case KNOCKBACK -> player.knockback(a[0] * (1 - act.arg(3, 0)), a[1], a[2], player.damageSources().generic(), 0f);
            case EXPLOSION -> level.explode(null, null,
                    new SimpleExplosionDamageCalculator(false, false, Optional.of((float) (a[4] * (1 - act.arg(5, 0)))), Optional.empty()),
                    a[0], a[1], a[2], (float) a[3], false, Level.ExplosionInteraction.NONE);
            case LUNGE -> {
                var spear = new ItemStack(Items.IRON_SPEAR);
                spear.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.LUNGE), (int) a[0]);
                holding(player, spear, () -> spear.get(DataComponents.PIERCING_WEAPON).attack(player, EquipmentSlot.MAINHAND));
            }
            case SMASH -> {
                // A smash needs something to hit: a husk that stands there for this one blow.
                var target = EntityTypes.HUSK.create(level, EntitySpawnReason.COMMAND);
                target.snapTo(player.position(), 0f, 0f);
                target.setNoAi(true);
                level.addFreshEntity(target);
                try {
                    holding(player, new ItemStack(Items.MACE), () -> player.attack(target));
                } finally {
                    target.discard();
                }
            }
        }
    }

    private static void holding(ServerPlayer player, ItemStack item, Runnable act) {
        var before = player.getMainHandItem();
        player.setItemInHand(InteractionHand.MAIN_HAND, item);
        try {
            act.run();
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, before);
        }
    }
}
