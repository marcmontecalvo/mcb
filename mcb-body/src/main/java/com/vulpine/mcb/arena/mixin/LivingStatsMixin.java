package com.vulpine.mcb.arena.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.vulpine.mcb.arena.ArenaLogic;
import com.vulpine.mcb.arena.ArenaRuntime;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The arena's damage and healing stats. A hit is measured as the health and absorption the entity really lost across
 * hurtServer (armour, enchantments, a blocked blow and overkill already counted in), so a killing blow counts only what
 * was left; a heal as what heal really gives back (capped at what was missing). Players' hurtServer reaches this one.
 */
@Mixin(LivingEntity.class)
public abstract class LivingStatsMixin {
    @Unique private boolean mcbarena$inHit;
    @Unique private boolean mcbarena$died;

    /**
     * Around the whole hit, so every way out of it is seen: a hit refused by Fabric's ALLOW_DAMAGE (friendly fire) returns
     * from the middle, past an injection at RETURN. A hit within a hit is part of the outer one.
     */
    @WrapMethod(method = "hurtServer")
    private boolean mcbarena$hit(ServerLevel level, DamageSource source, float amount, Operation<Boolean> original) {
        if (mcbarena$inHit) return original.call(level, source, amount);
        var self = (LivingEntity) (Object) this;
        float before = self.getHealth() + self.getAbsorptionAmount();
        mcbarena$died = false;
        mcbarena$inHit = true;
        try {
            return original.call(level, source, amount);
        } finally {
            mcbarena$inHit = false;
            float lost = ArenaLogic.healthLost(before, self.getHealth(), self.getAbsorptionAmount(), mcbarena$died);
            if (lost > 0) ArenaRuntime.hurt(self, source, lost);
        }
    }

    /** The hit kills: noted before {@code die} runs, since a Carpet fake player's refills its health. */
    @Inject(method = "hurtServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;die(Lnet/minecraft/world/damagesource/DamageSource;)V"))
    private void mcbarena$dies(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        mcbarena$died = true;
    }

    @Inject(method = "heal", at = @At("HEAD"))
    private void mcbarena$heal(float amount, CallbackInfo ci) {
        var self = (LivingEntity) (Object) this;
        if (!(self.level() instanceof ServerLevel)) return;
        float health = self.getHealth();
        if (health <= 0 || amount <= 0) return;
        float gained = Math.min(amount, self.getMaxHealth() - health);
        if (gained > 0) ArenaRuntime.healed(self, gained);
    }
}
