package com.vulpine.mcb.body;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Whatever a body is doing, a ghast's fireball that comes into its reach is hit back ({@link DeflectLogic}): on a bridge
 * over lava as in a fight. It takes the one tick the look and the swing take; what the hand was doing is let go, as a
 * player's would be.
 */
final class Fireballs {
    private Fireballs() {}

    /** What was sent back this tick, or null. */
    static Map<String, Object> sendBack(ServerPlayer player) {
        if (player.isSleeping() || player.isSpectator()) return null;
        double reach = player.entityInteractionRange();
        for (var ball : player.level().getEntitiesOfClass(LargeFireball.class, player.getBoundingBox().inflate(reach + 2))) {
            if (!ball.isAlive() || ball.getOwner() instanceof Player) continue;
            Vec3 eye = player.getEyePosition(), at = ball.getBoundingBox().getCenter().subtract(eye), moves = ball.getDeltaMovement();
            var ghast = ball.getOwner() instanceof LivingEntity owner && owner.isAlive() && owner.level() == player.level() ? owner : null;
            Vec3 from = ghast == null ? null : ghast.getBoundingBox().getCenter().subtract(eye);
            Vec3 drift = ghast == null ? Vec3.ZERO : ghast.position().subtract(ghast.xo, ghast.yo, ghast.zo);
            var look = DeflectLogic.back(xyz(at), ball.getBbWidth() / 2 + ball.getPickRadius(), xyz(moves), reach,
                    from == null ? null : xyz(from), xyz(drift));
            if (look == null || !player.hasLineOfSight(ball)) continue;
            if (player.isUsingItem()) player.stopUsingItem();
            BodyBuild.aim(player, look.yaw(), look.pitch());
            player.attack(ball);
            player.swingAndResetAttackStrength(InteractionHand.MAIN_HAND, player.getMainHandItem().getInteractAnimation(), false);
            player.resetAttackStrengthTicker();
            var out = new LinkedHashMap<String, Object>();
            out.put("from", ghast == null ? "unknown" : BodyEntity.typeId(ghast));
            out.put("blocks", from == null ? -1 : Math.round(from.length() * 10) / 10.0);
            out.put("turned", ball.getDeltaMovement().dot(moves) < 0);
            return out;
        }
        return null;
    }

    private static double[] xyz(Vec3 v) { return new double[] {v.x, v.y, v.z}; }
}
