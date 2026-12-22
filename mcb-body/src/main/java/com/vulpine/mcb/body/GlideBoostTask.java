package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The glide_boost op: a body on its elytra throws wind charges low and ahead of the glide ({@link GlideBoostLogic}) to carry
 * it faster and further, for a chase or an escape. The request names the heading ({@code yaw}, default the body's own) and the
 * chain ({@code throws}, default 3). The reply carries the ground covered, the top speed and the health the landing cost.
 * After the last throw the body glides on with a flare close to the ground, so the landing is the glide's, not a fall's.
 */
final class GlideBoostTask implements BodyEntity.Task {
    static final int DEFAULT_THROWS = 3;
    /** Ticks the whole boost may take, takeoff to landing. */
    static final int TIMEOUT_TICKS = 700;
    /** Blocks over the ground at which the landing flare starts, and its look (up). */
    static final double FLARE_HEIGHT = 10, DESCEND_HEIGHT = 24;
    static final float FLARE_PITCH = -35f, CRUISE_PITCH = 8f, DESCEND_PITCH = 30f;
    private static final int SKY_DOWN = 120;
    private static final int TRACE_EVERY = 4;

    private final long sequence;
    private final float yaw;
    private final GlideBoostLogic.Boost boost;
    private final float healthBefore;
    private final ItemStack probe = new ItemStack(Items.WIND_CHARGE);
    private final StringBuilder trace = new StringBuilder();
    private double startX, startZ, lastX, lastZ, topSpeed, speed, flown;
    private int ticks, glideStart = -1;
    private boolean jump, rocketLit;

    private GlideBoostTask(long sequence, float yaw, int chain, float healthBefore) {
        this.sequence = sequence; this.yaw = yaw; this.boost = new GlideBoostLogic.Boost(chain); this.healthBefore = healthBefore;
    }

    static GlideBoostTask start(ServerPlayer player, JsonObject request, long sequence) {
        int chain = request.has("throws") ? request.get("throws").getAsInt() : DEFAULT_THROWS;
        if (chain < 1 || chain > 8) throw new BodyActions.Fail("bad_throws");
        if (DiveTask.wornElytra(player) == null && BodyEntity.carried(player, DiveTask.ELYTRA) == null) throw new BodyActions.Fail("no_elytra");
        if (count(player, GlideBoostLogic.CHARGE) < chain) throw new BodyActions.Fail("no_wind_charge");
        float yaw = request.has("yaw") ? request.get("yaw").getAsFloat() : player.getYRot();
        var task = new GlideBoostTask(sequence, yaw, chain, player.getHealth());
        task.startX = task.lastX = player.getX();
        task.startZ = task.lastZ = player.getZ();
        return task;
    }

    /** Blocks of air under the feet, up to {@link #SKY_DOWN}. */
    static double clearance(ServerPlayer player) {
        var level = player.level();
        var at = player.blockPosition();
        for (int open = 0; open < SKY_DOWN; open++) {
            var pos = new BlockPos(at.getX(), at.getY() - open, at.getZ());
            if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) return Math.max(0, player.getY() - (pos.getY() + 1));
        }
        return SKY_DOWN;
    }

    private static int count(ServerPlayer player, String item) {
        var stack = BodyEntity.carried(player, item);
        return stack == null ? 0 : stack.getCount();
    }

    @Override public String name() { return "glide_boost"; }
    @Override public long requestSequence() { return sequence; }

    @Override public String step(ServerPlayer player) {
        if (++ticks > TIMEOUT_TICKS) return "boost_stuck";
        speed = Math.hypot(player.getX() - lastX, player.getZ() - lastZ);
        lastX = player.getX(); lastZ = player.getZ();
        flown = Math.hypot(lastX - startX, lastZ - startZ);
        jump = false;
        double height = clearance(player);
        if (player.isFallFlying()) {
            if (glideStart < 0) glideStart = ticks;
            topSpeed = Math.max(topSpeed, speed);
        }
        if (boost.phase() == GlideBoostLogic.Phase.DONE) return land(player, height);
        boolean cooling = player.getCooldowns().isOnCooldown(probe);
        var view = new GlideBoostLogic.View(player.onGround(), player.isFallFlying(), DiveTask.wornElytra(player) != null,
                count(player, GlideBoostLogic.ROCKET), count(player, GlideBoostLogic.CHARGE), height, speed, cooling, player.getDeltaMovement().y);
        var step = boost.next(view);
        if (ticks % TRACE_EVERY == 1 && trace.length() < 4000) {
            trace.append(String.format("%d:%s h%.1f s%.2f t%d w%d g%d vy%.2f j%d; ", ticks, boost.phase().name().charAt(0), height, speed, boost.thrown(),
                    view.worn() ? 1 : 0, view.gliding() ? 1 : 0, view.vy(), step.jump() ? 1 : 0));
        }
        if (boost.phase() == GlideBoostLogic.Phase.GIVEN_UP) return boost.why();
        if (step.wear()) DiveTask.putOn(player);
        jump = step.jump();
        if (jump) DiveTask.openWings(player);
        if (!Float.isNaN(step.pitch())) BodyBuild.aim(player, yaw, step.pitch());
        if (step.rocket() && !rocketLit) {
            BodyBuild.selectItem(player, GlideBoostLogic.ROCKET);
            if (player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction()) rocketLit = true;
        }
        if (step.selectCharge() && !GlideBoostLogic.CHARGE.equals(BodyEntity.heldId(player))) BodyBuild.selectItem(player, GlideBoostLogic.CHARGE);
        if (step.throwNow()
                && player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction()) {
            boost.threw();
        }
        return null;
    }

    /** After the last throw: glide on, level off close to the ground, and finish where the feet touch it. */
    private String land(ServerPlayer player, double height) {
        if (player.onGround() || !player.isFallFlying() && height < 1.5) return "done";
        BodyBuild.aim(player, yaw, height < FLARE_HEIGHT ? FLARE_PITCH : height > DESCEND_HEIGHT ? DESCEND_PITCH : CRUISE_PITCH);
        return null;
    }

    @Override public BodyRuntime.Controls controls(ServerPlayer player, int tick) {
        if (!jump) return null;
        return new BodyRuntime.Controls("native-glide-boost", tick, tick, tick + 2, 2, 0, 0, 0, 0, true,
                false, false, false, false, false, false, player.getInventory().getSelectedSlot());
    }

    @Override public Map<String, Object> result(ServerPlayer player) {
        var out = new LinkedHashMap<String, Object>();
        out.put("ticks", ticks);
        out.put("thrown", boost.thrown());
        out.put("flown", Math.round(flown * 100) / 100.0);
        out.put("top_speed", Math.round(topSpeed * 20 * 100) / 100.0);
        out.put("glide_ticks", glideStart < 0 ? 0 : ticks - glideStart);
        out.put("health_lost", Math.round((healthBefore - player.getHealth()) * 10) / 10.0);
        out.put("trace", trace.toString());
        return out;
    }

    @Override public Map<String, Object> failure(ServerPlayer player) {
        var out = new LinkedHashMap<String, Object>();
        out.put("phase", boost.phase().name());
        out.put("why", boost.why());
        out.put("thrown", boost.thrown());
        out.put("ticks", ticks);
        out.put("flown", Math.round(flown * 100) / 100.0);
        out.put("trace", trace.toString());
        return out;
    }
}
