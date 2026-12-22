package com.vulpine.mcb.body.mixin;

import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A rocket's life is random in play; a recording states it, so the replay boosts for the same ticks (ItemActs). */
@Mixin(FireworkRocketEntity.class)
public interface RocketLifetimeAccessor {
    @Accessor("lifetime")
    void mcbbody$setLifetime(int ticks);
}
