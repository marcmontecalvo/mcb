package com.vulpine.mcb.body.mixin;

import com.vulpine.mcb.body.BodyHub;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every way a player's menu closes ends here, before the menu is gone. Observes only. */
@Mixin(ServerPlayer.class)
public abstract class MenuCloseMixin {
    @Inject(method = "doCloseContainer", at = @At("HEAD"))
    private void mcbbody$closing(CallbackInfo ci) {
        BodyHub.closing((ServerPlayer) (Object) this);
    }
}