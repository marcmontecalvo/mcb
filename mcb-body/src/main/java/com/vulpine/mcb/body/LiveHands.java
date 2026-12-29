package com.vulpine.mcb.body;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** {@link LeapMotor} over the live player: what the body reads of itself, and its hands. */
final class LiveHands implements LeapMotor.Hands {
    private final ServerPlayer player;

    private LiveHands(ServerPlayer player) { this.player = player; }

    /** One tick of the leap; what it uses it uses now, the rest are the keys for the body's next move. */
    static BodyRuntime.Controls leap(LeapMotor motor, ServerPlayer p, int tick, RouteGeometry.Reader world) {
        var v = p.getDeltaMovement();
        var in = motor.tick(new LeapMotor.Body(p.getX(), p.getY(), p.getZ(), v.x, v.y, v.z, p.getYRot(), p.getXRot(), p.onGround(),
                p.isInWater(), p.getFoodData().getFoodLevel(), LiveSense.fallBody(p)), world, new LiveHands(p));
        return new BodyRuntime.Controls("native-leap", tick, tick, tick + 2, 2, in.forward(), 0, in.turn(), in.tilt(), in.jump(), false,
                in.sprint(), false, false, false, false, p.getInventory().getSelectedSlot());
    }

    @Override public boolean carries(String item) { return BodyEntity.carried(player, item) != null; }

    @Override
    public boolean cooling(String item) {
        var stack = BodyEntity.carried(player, item);
        return stack != null && player.getCooldowns().isOnCooldown(stack);
    }

    @Override public void hold(String item) { if (carries(item) && !item.equals(BodyEntity.heldId(player))) BodyBuild.selectItem(player, item); }

    @Override
    public boolean use(String item) {
        if (!carries(item)) return false;
        hold(item);
        if (item.equals(Leap.CHARGE)) return used();
        // A bucket acts on what its own ray meets: nothing is poured or filled anywhere but straight below.
        boolean scoop = item.equals(Leap.BUCKET);
        Vec3 eye = player.getEyePosition();
        var hit = player.level().clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(player.blockInteractionRange())),
                ClipContext.Block.OUTLINE, scoop ? ClipContext.Fluid.SOURCE_ONLY : ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK) return false;
        BlockPos at = scoop ? hit.getBlockPos() : hit.getBlockPos().relative(hit.getDirection());
        if (at.getX() != player.getBlockX() || at.getZ() != player.getBlockZ()) return false;
        if (scoop && !player.level().getFluidState(at).isSource()) return false;
        try {
            BodyBuild.checkArenaUse(player, at);
            BodyBuild.checkPermission(player, at);
        } catch (BodyActions.Fail refused) {
            return false;
        }
        return used();
    }

    private boolean used() {
        return player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction();
    }
}
