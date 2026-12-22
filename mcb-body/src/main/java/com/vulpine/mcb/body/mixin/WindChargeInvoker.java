package com.vulpine.mcb.body.mixin;

import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The movement recorder bursts a wind charge at a stated point (ItemActs). */
@Mixin(WindCharge.class)
public interface WindChargeInvoker {
    @Invoker("explode")
    void mcbbody$explode(Vec3 at);
}
