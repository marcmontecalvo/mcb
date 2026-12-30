package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.body.WindLift.Method;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The wind_lift op: one measured launch for the wind-lift table ({@code scripts/combat-trial.py --measure wind-lift}).
 * The body, standing on flat ground with a wind charge, launches itself the way {@code method} says (WindLogic: stand,
 * jump or sprint_jump; {@code throw_after_jump} ticks apart when the request names another timing) and a {@link LiftMeter}
 * records the greatest height of the feet above the start and the ticks the charge's item cooldown lasts. The reply
 * carries both, and the health the landing cost. One sample a call; the script repeats it.
 */
final class WindLiftTask implements BodyEntity.Task {
    /** A sprint jump runs this many ticks on the ground before the jump. */
    static final int RUN_UP = 12;
    /** A sample that is not whole by this many ticks is stuck (the cooldown, the rise and the fall take about 3 s). */
    static final int TIMEOUT_TICKS = 300;

    private final long sequence;
    private final Method method;
    private final int throwAfterJump;
    private final WindLogic.Launch launch;
    private final float yaw;
    private final float healthBefore;
    /** Where it threw, for how far the launch carries the body along. */
    private net.minecraft.world.phys.Vec3 thrownAt;
    private final LiftMeter meter = new LiftMeter();
    private final ItemStack probe = new ItemStack(Items.WIND_CHARGE);
    private int ticks;
    private int runUp;
    private boolean jump;
    private boolean run;

    private WindLiftTask(long sequence, Method method, int throwAfterJump, float yaw, float healthBefore) {
        this.sequence = sequence; this.method = method; this.throwAfterJump = throwAfterJump;
        this.launch = new WindLogic.Launch(method, throwAfterJump); this.yaw = yaw; this.healthBefore = healthBefore;
    }

    /** The launch the request names ({@code method}: stand, jump or sprint_jump; default jump). */
    static Method method(JsonObject request) {
        if (!request.has("method")) return Method.JUMP;
        String name = request.get("method").getAsString().toLowerCase(Locale.ROOT);
        for (Method m : Method.values()) if (m.key().equals(name)) return m;
        throw new BodyActions.Fail("unknown_method");
    }

    /** Ticks from the jump to the throw the request asks for (default: the launch's own timing). */
    static int throwAfterJump(JsonObject request) {
        if (!request.has("throw_after_jump")) return WindLogic.THROW_AFTER_JUMP;
        int ticks = request.get("throw_after_jump").getAsInt();
        if (Math.abs(ticks) > WindLogic.MAX_THROW_AFTER_JUMP) throw new BodyActions.Fail("bad_throw_after_jump");
        return ticks;
    }

    static WindLiftTask start(ServerPlayer player, JsonObject request, long sequence) {
        var method = method(request);
        int throwAfterJump = throwAfterJump(request);
        if (BodyEntity.carried(player, WindLogic.CHARGE) == null) throw new BodyActions.Fail("no_charge");
        if (!player.onGround()) throw new BodyActions.Fail("not_on_ground");
        return new WindLiftTask(sequence, method, throwAfterJump, player.getYRot(), player.getHealth());
    }

    @Override public String name() { return "wind_lift"; }
    @Override public long requestSequence() { return sequence; }

    @Override public String step(ServerPlayer player) {
        if (++ticks > TIMEOUT_TICKS) return "launch_stuck";
        BodyBuild.aim(player, yaw, WindLogic.PITCH_DOWN);
        jump = false;
        run = false;
        boolean cooling = player.getCooldowns().isOnCooldown(probe);
        boolean threw = false;
        if (!meter.started()) {
            if (method == Method.SPRINT_JUMP && player.onGround() && runUp++ < RUN_UP) { run = true; return null; }
            if (!player.onGround()) return "not_on_ground";
            if (BodyEntity.carried(player, WindLogic.CHARGE) == null) return "no_charge";
            if (!cooling && WindLogic.CHARGE.equals(BodyEntity.heldId(player))) meter.start(player.getY());
        }
        if (meter.started()) {
            var step = launch.next(player.onGround(), player.getDeltaMovement().horizontalDistance(), WindLogic.CHARGE.equals(BodyEntity.heldId(player)), cooling);
            if (step.selectCharge()) BodyBuild.selectItem(player, WindLogic.CHARGE);
            jump = step.jump();
            run = method == Method.SPRINT_JUMP;  // to the jump and through the air, as a fight does
            if (step.throwNow()
                    && player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction()) {
                threw = true;
                launch.threw();
                thrownAt = player.position();
                cooling = player.getCooldowns().isOnCooldown(probe);
            }
            meter.observe(player.onGround(), player.getY(), threw, cooling);
            return meter.done() ? "done" : null;
        }
        if (!WindLogic.CHARGE.equals(BodyEntity.heldId(player))) BodyBuild.selectItem(player, WindLogic.CHARGE);
        return null;
    }

    @Override public BodyRuntime.Controls controls(ServerPlayer player, int tick) {
        double forward = method == Method.SPRINT_JUMP && run ? 1 : 0;
        if (forward == 0 && !jump) return null;
        return new BodyRuntime.Controls("native-wind-lift", tick, tick, tick + 2, 2, forward, 0, 0, 0, jump,
                false, run, false, false, false, false, player.getInventory().getSelectedSlot());
    }

    @Override public Map<String, Object> result(ServerPlayer player) {
        var sample = meter.sample();
        var out = new LinkedHashMap<String, Object>();
        out.put("method", method.key());
        out.put("throw_after_jump", throwAfterJump);
        out.put("peak", Math.round(sample.peak() * 1000) / 1000.0);
        out.put("cooldown_ticks", sample.cooldownTicks());
        out.put("air_ticks", sample.airTicks());
        out.put("carried", thrownAt == null ? 0 : Math.round(Math.hypot(player.getX() - thrownAt.x, player.getZ() - thrownAt.z) * 100) / 100.0);
        out.put("health_lost", Math.round((healthBefore - player.getHealth()) * 10) / 10.0);
        return out;
    }

    @Override public Map<String, Object> failure(ServerPlayer player) {
        return Map.of("method", method.key(), "ticks", ticks, "thrown", meter.thrown());
    }
}
