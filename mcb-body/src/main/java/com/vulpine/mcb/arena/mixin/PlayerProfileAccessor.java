package com.vulpine.mcb.arena.mixin;

import com.mojang.authlib.GameProfile;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A player's profile holds its skin, and the game never changes it ({@link com.vulpine.mcb.arena.TeamSkins}). */
@Mixin(Player.class)
public interface PlayerProfileAccessor {
    @Mutable
    @Accessor("gameProfile")
    void mcbarena$setGameProfile(GameProfile profile);
}