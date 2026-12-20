package com.vulpine.mcb.lab;

import com.vulpine.mcb.lab.mixin.PlayerStateAccessor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * Lab-side player operations. Works on any named player (Carpet body, human,
 * Baritone client); never imports Carpet. Calls are exclusively on the server thread.
 */
final class LabFixture {
    private LabFixture() {}

    static ServerPlayer named(MinecraftServer server, String name) {
        var player = server.getPlayerList().getPlayerByName(name);
        if (player == null) throw new IllegalArgumentException("player_not_present");
        return player;
    }

    /** Ordinary survival player state at a pose; shared by every scored subject. */
    static void resetPlayer(MinecraftServer server, ServerPlayer player, double x, double y, double z,
                            float yaw, float pitch) {
        player.stopRiding();
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.getInventory().clearContent();
        for (var slot : EquipmentSlot.values()) player.setItemSlot(slot, ItemStack.EMPTY);
        player.removeAllEffects();
        // Reset every instantiated attribute to its ordinary player default.
        var defaults = Player.createAttributes().build();
        for (var value : BuiltInRegistries.ATTRIBUTE) {
            var attribute = BuiltInRegistries.ATTRIBUTE.wrapAsHolder(value);
            var instance = player.getAttribute(attribute);
            if (instance != null) {
                instance.removeModifiers();
                instance.setBaseValue(defaults.getBaseValue(attribute));
            }
        }
        player.setHealth(player.getMaxHealth());
        ((PlayerStateAccessor) player).mcblab$setFoodData(new FoodData());
        player.getAbilities().flying = false;
        player.getAbilities().mayfly = false;
        player.getAbilities().instabuild = false;
        player.getAbilities().invulnerable = false;
        player.getAbilities().mayBuild = true;
        player.getAbilities().setWalkingSpeed(0.1F);
        player.getAbilities().setFlyingSpeed(0.05F);
        player.setPermanentlyInvulnerable(false);
        player.setPose(Pose.STANDING);
        player.clearFire();
        player.clearFreeze();
        player.fallDistance = 0;
        player.hurtTime = 0;
        player.setInvulnerableTime(0);
        player.teleportTo(server.overworld(), x, y, z, Set.of(), yaw, pitch, true);
        player.setDeltaMovement(Vec3.ZERO);
        player.getInventory().setSelectedSlot(0);
        player.onUpdateAbilities();
    }

    /** A lethal hit through the ordinary damage path (natural death reporting). */
    static void deathProof(MinecraftServer server, ServerPlayer player) {
        player.hurtServer(server.overworld(), player.damageSources().genericKill(), 1000);
    }
}
