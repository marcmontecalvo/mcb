package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;

/**
 * The pearl_close op: an ender pearl thrown to close on a foe too far to walk to ({@link PearlCloseLogic}). The request names
 * the foe's feet ({@code x}, {@code z}); the throw is chosen from looks flown against the real blocks
 * ({@link PearlLanding#close}), so the body comes down on safe ground a standoff short of the foe. The reply carries the
 * gap before and after, the ticks in the air and the health the arrival cost. Anything it will not do (no pearl, not
 * enough health to spare the 5 the pearl takes, a foe too near or too far, no safe landing) is said at once, no throw made.
 */
final class PearlCloseTask implements BodyEntity.Task {
    static final String PEARL = "minecraft:ender_pearl";
    /** Ticks the pearl may take to land the body, from the throw. */
    static final int FLIGHT_TICKS = 100;
    /** Ticks the throw itself may be refused (cooldown, item use) before it is given up. */
    static final int THROW_TICKS = 10;

    private final long sequence;
    private final double fx, fz, startX, startZ, gapBefore;
    private final PearlLanding.Shot shot;
    private final float healthBefore;
    private double lastX, lastZ, gapAfter;
    private int ticks, thrownAt = -1;
    private boolean arrived;

    private PearlCloseTask(long sequence, double fx, double fz, PearlLanding.Shot shot, ServerPlayer player) {
        this.sequence = sequence; this.fx = fx; this.fz = fz; this.shot = shot; this.healthBefore = player.getHealth();
        startX = lastX = player.getX();
        startZ = lastZ = player.getZ();
        gapBefore = gapAfter = Math.hypot(fx - startX, fz - startZ);
    }

    static PearlCloseTask start(ServerPlayer player, JsonObject request, long sequence) {
        if (!request.has("x") || !request.has("z")) throw new BodyActions.Fail("no_target");
        double fx = request.get("x").getAsDouble(), fz = request.get("z").getAsDouble();
        var pearl = BodyEntity.carried(player, PEARL);
        String refused = PearlCloseLogic.refuse(Math.hypot(fx - player.getX(), fz - player.getZ()), player.getHealth(),
                pearl == null ? 0 : pearl.getCount(), pearl != null && player.getCooldowns().isOnCooldown(pearl));
        if (refused != null) throw new BodyActions.Fail(refused);
        var shot = PearlLanding.close(player, fx, fz);
        if (shot == null) throw new BodyActions.Fail("no_landing");
        return new PearlCloseTask(sequence, fx, fz, shot, player);
    }

    @Override public boolean teleports() { return true; }
    @Override public String name() { return "pearl_close"; }
    @Override public long requestSequence() { return sequence; }

    @Override public String step(ServerPlayer player) {
        ticks++;
        double x = player.getX(), z = player.getZ();
        boolean jumped = PearlCloseLogic.arrived(lastX, lastZ, x, z);
        lastX = x; lastZ = z;
        if (thrownAt < 0) {
            if (ticks > THROW_TICKS) return "throw_refused";
            if (player.isUsingItem()) player.stopUsingItem();
            BodyBuild.selectItem(player, PEARL);
            BodyBuild.aim(player, shot.yaw(), shot.pitch());
            if (player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction()) thrownAt = ticks;
            return null;
        }
        if (jumped) {
            arrived = true;
            gapAfter = Math.hypot(fx - x, fz - z);
            return "done";
        }
        return ticks - thrownAt > FLIGHT_TICKS ? "pearl_lost" : null;
    }

    @Override public BodyRuntime.Controls controls(ServerPlayer player, int tick) { return null; }

    @Override public Map<String, Object> result(ServerPlayer player) {
        var out = new LinkedHashMap<String, Object>();
        out.put("ticks", ticks);
        out.put("flight_ticks", thrownAt < 0 ? 0 : ticks - thrownAt);
        out.put("gap_before", Math.round(gapBefore * 100) / 100.0);
        out.put("gap_after", Math.round(gapAfter * 100) / 100.0);
        out.put("moved", Math.round(Math.hypot(lastX - startX, lastZ - startZ) * 100) / 100.0);
        out.put("health_lost", Math.round((healthBefore - player.getHealth()) * 10) / 10.0);
        out.put("arrived", arrived);
        return out;
    }

    @Override public Map<String, Object> failure(ServerPlayer player) {
        var out = result(player);
        out.put("thrown", thrownAt >= 0);
        return out;
    }
}
