package com.vulpine.mcb.body;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * The riptide op: one Riptide launch from water ({@link RiptideLogic}), measured. The body, in water with a Riptide
 * trident, charges it looking straight up, lets go, rides the spin and takes the mace out for the fall; the reply
 * carries the greatest height above the start and the health the landing cost, to set against {@code Weapons.riptidePeak}.
 * The blow itself is the smash's, which starts from this rise.
 */
final class RiptideTask implements BodyEntity.Task {
    private final long sequence;
    private final int level;
    private final RiptideLogic.Launch launch = new RiptideLogic.Launch();
    private final float healthBefore;
    private final double startY;
    private double peak;
    private int ticks, spinTicks;
    private float yaw;
    private final AirStrike strike;
    private boolean forward;

    private RiptideTask(long sequence, int level, float healthBefore, double startY, float yaw, AirStrike strike) {
        this.strike = strike; this.sequence = sequence; this.level = level; this.healthBefore = healthBefore; this.startY = startY; this.yaw = yaw;
    }

    static int level(ServerPlayer player, ItemStack trident) {
        if (trident == null || trident.isEmpty()) return 0;
        return player.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(Enchantments.RIPTIDE)
                .map(h -> EnchantmentHelper.getItemEnchantmentLevel(h, trident)).orElse(0);
    }

    static RiptideTask start(ServerPlayer player, com.google.gson.JsonObject request, long sequence) {
        var trident = BodyEntity.carried(player, RiptideLogic.TRIDENT);
        int level = level(player, trident);
        var why = RiptideLogic.refuse(trident != null, level, player.isInWaterOrRain());
        if (why != null) throw new BodyActions.Fail(why);
        if (BodyEntity.carried(player, DiveTask.MACE) == null) throw new BodyActions.Fail("no_mace");
        return new RiptideTask(sequence, level, player.getHealth(), player.getY(), player.getYRot(),
                AirStrike.of(player, request, player.getX(), player.getZ()));
    }

    /** A Riptide rise inside a fight: from the water the body stands in, ending in the mace blow on the mob it fights. */
    static RiptideTask fight(ServerPlayer player, net.minecraft.world.entity.LivingEntity target, double lineX, double lineZ) {
        var trident = BodyEntity.carried(player, RiptideLogic.TRIDENT);
        int level = level(player, trident);
        var why = RiptideLogic.refuse(trident != null, level, player.isInWaterOrRain());
        if (why != null) throw new BodyActions.Fail(why);
        if (BodyEntity.carried(player, DiveTask.MACE) == null) throw new BodyActions.Fail("no_mace");
        return new RiptideTask(0, level, player.getHealth(), player.getY(), FightLogic.yaw(lineX, lineZ), AirStrike.on(target, lineX, lineZ));
    }

    AirStrike strike() { return strike; }

    @Override public String name() { return "riptide"; }
    @Override public long requestSequence() { return sequence; }

    @Override public String step(ServerPlayer player) {
        ticks++;
        peak = Math.max(peak, player.getY() - startY);
        var view = new RiptideLogic.View(player.isInWaterOrRain(), RiptideLogic.TRIDENT.equals(BodyEntity.heldId(player)),
                player.isUsingItem(), player.isAutoSpinAttack(), player.getDeltaMovement().y);
        var step = launch.next(view);
        switch (launch.phase()) {
            case GIVEN_UP -> { return launch.why(); }
            case DONE -> {
                if (strike == null) return player.onGround() || player.isInWater() ? "done" : null;
                boolean down = strike.step(player);
                forward = strike.forward() > 0;
                return down || player.onGround() ? "done" : null;
            }
            default -> { }
        }
        if (!Float.isNaN(step.pitch())) BodyBuild.aim(player, yaw, step.pitch());
        if (step.select()) BodyBuild.selectItem(player, RiptideLogic.TRIDENT);
        if (step.use()) player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND);
        if (step.release()) player.releaseUsingItem();
        if (step.mace() && !DiveTask.MACE.equals(BodyEntity.heldId(player))) BodyBuild.selectItem(player, DiveTask.MACE);
        if (player.isAutoSpinAttack()) spinTicks++;
        return null;
    }

    @Override public BodyRuntime.Controls controls(ServerPlayer player, int tick) {
        if (!forward) return null;
        return new BodyRuntime.Controls("native-riptide", tick, tick, tick + 2, 2, 1, 0, 0, 0, false,
                false, false, false, false, false, false, player.getInventory().getSelectedSlot());
    }

    @Override public Map<String, Object> result(ServerPlayer player) {
        var out = new LinkedHashMap<String, Object>();
        out.put("level", level);
        out.put("peak", Math.round(peak * 1000) / 1000.0);
        out.put("spin_ticks", spinTicks);
        out.put("ticks", ticks);
        out.put("health_lost", Math.round((healthBefore - player.getHealth()) * 10) / 10.0);
        if (strike != null) strike.report(out);
        return out;
    }

    @Override public Map<String, Object> failure(ServerPlayer player) {
        var out = new LinkedHashMap<String, Object>();
        out.put("phase", launch.phase().name());
        out.put("why", launch.why());
        out.put("ticks", ticks);
        out.put("peak", Math.round(peak * 1000) / 1000.0);
        return out;
    }
}
