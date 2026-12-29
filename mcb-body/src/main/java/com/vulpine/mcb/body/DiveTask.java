package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The dive op: one elytra dive for the dive smash ({@link DiveLogic}). The body, with an elytra, a firework rocket and a
 * mace, rockets up over the target point (x, y, z in the request: where the feet of whatever it dives on stand), dives
 * at it, takes the elytra off where the fall lands there and falls with the mace in hand; the reply says where it
 * came down. The blow itself is the smash's ({@code SmashLogic}), which starts from this fall; the op measures the
 * approach so it can be checked live before the choice layer prices it.
 */
final class DiveTask implements BodyEntity.Task {
    static final String ELYTRA = "minecraft:elytra", MACE = "minecraft:mace";
    /** Ticks the whole dive may take, from the takeoff to the landing. */
    static final int TIMEOUT_TICKS = 900;
    /** Blocks of open sky the body looks up for. */
    private static final int SKY = 100;
    private static final int TRACE_EVERY = 4;

    private final long sequence;
    private double tx, ty, tz;
    /** The mob the dive follows (a fight's target moves): null for the op, which dives on a fixed point. */
    private final net.minecraft.world.entity.LivingEntity follow;
    private final DiveLogic.Dive dive;
    private final float healthBefore;
    private final AirStrike strike;
    private boolean forward;
    private int ticks, releasedAt = -1;
    private double releasedHeight, releasedFall;
    private double startX, startZ, lastGap = Double.NaN;
    private boolean jump, rocketLit;
    private double lastX, lastZ;
    /** A look every few ticks (height over the target, flat gap, vertical and flat speed, phase), for a dive that went wrong. */
    private final StringBuilder trace = new StringBuilder();

    private DiveTask(long sequence, double tx, double ty, double tz, DiveLogic.Dive dive, float healthBefore, AirStrike strike,
                     net.minecraft.world.entity.LivingEntity follow) {
        this.follow = follow; this.strike = strike; this.sequence = sequence; this.tx = tx; this.ty = ty; this.tz = tz; this.dive = dive; this.healthBefore = healthBefore;
    }

    static DiveTask start(ServerPlayer player, JsonObject request, long sequence) {
        if (!request.has("x") || !request.has("y") || !request.has("z")) throw new BodyActions.Fail("no_target");
        double tx = request.get("x").getAsDouble(), ty = request.get("y").getAsDouble(), tz = request.get("z").getAsDouble();
        double drop = request.has("drop") ? request.get("drop").getAsDouble() : DiveLogic.CLIMB[1] - DiveLogic.CLIMB_MARGIN;
        if (wornElytra(player) == null && BodyEntity.carried(player, ELYTRA) == null) throw new BodyActions.Fail("no_elytra");
        if (BodyEntity.carried(player, DiveLogic.ROCKET) == null) throw new BodyActions.Fail("no_rocket");
        if (BodyEntity.carried(player, MACE) == null) throw new BodyActions.Fail("no_mace");
        var dive = new DiveLogic.Dive(room(player), drop);
        if (dive.phase() == DiveLogic.Phase.GIVEN_UP) throw new BodyActions.Fail(dive.why());
        return new DiveTask(sequence, tx, ty, tz, dive, player.getHealth(), AirStrike.of(player, request, tx, tz), null);
    }

    /** The drop the fight prices a dive at: one rocket's flight ({@code Weapons.DIVE_MAX}, which a test keeps equal to this). */
    static final double FIGHT_DROP = DiveLogic.CLIMB[0] - DiveLogic.CLIMB_MARGIN;

    /** A dive inside a fight: on the mob it fights, which it follows, ending in the mace blow ({@link AirStrike}). */
    static DiveTask fight(ServerPlayer player, net.minecraft.world.entity.LivingEntity target, double lineX, double lineZ) {
        if (wornElytra(player) == null && BodyEntity.carried(player, ELYTRA) == null) throw new BodyActions.Fail("no_elytra");
        if (BodyEntity.carried(player, DiveLogic.ROCKET) == null) throw new BodyActions.Fail("no_rocket");
        if (BodyEntity.carried(player, MACE) == null) throw new BodyActions.Fail("no_mace");
        var dive = new DiveLogic.Dive(room(player), FIGHT_DROP);
        if (dive.phase() == DiveLogic.Phase.GIVEN_UP) throw new BodyActions.Fail(dive.why());
        return new DiveTask(0, target.getX(), target.getY(), target.getZ(), dive, player.getHealth(), AirStrike.on(target, lineX, lineZ), target);
    }

    AirStrike strike() { return strike; }

    /** Open blocks over the body's head, up to {@link #SKY}. */
    static double room(ServerPlayer player) {
        var level = player.level();
        var at = player.blockPosition().above(2);
        int open = 0;
        while (open < SKY && level.getBlockState(new BlockPos(at.getX(), at.getY() + open, at.getZ())).getCollisionShape(level, at.above(open)).isEmpty()) open++;
        return open;
    }

    static ItemStack wornElytra(ServerPlayer player) {
        var chest = player.getItemBySlot(EquipmentSlot.CHEST);
        return BodyGear.id(chest).equals(ELYTRA) ? chest : null;
    }

    /** The elytra goes on the chest (what was there goes where the elytra was). */
    static void putOn(ServerPlayer player) {
        if (wornElytra(player) != null) return;
        var inv = player.getInventory();
        int i = bestElytra(player);
        if (i < 0) throw new BodyActions.Fail("no_elytra");
        var on = player.getItemBySlot(EquipmentSlot.CHEST).copy();
        var elytra = inv.getItem(i).copy();
        player.setItemSlot(EquipmentSlot.CHEST, elytra);
        inv.setItem(i, on);
        player.containerMenu.broadcastChanges();
    }

    /** The slot of the carried elytra that lasts longest; -1 with none. */
    static int bestElytra(ServerPlayer player) {
        int best = -1;
        for (int i = 0; i < 36; i++) {
            var stack = player.getInventory().getItem(i);
            if (BodyGear.id(stack).equals(ELYTRA) && (best < 0 || uses(stack) > uses(player.getInventory().getItem(best)))) best = i;
        }
        return best;
    }

    /** Seconds of gliding an elytra has left: the last point of its durability does not fly. */
    static int uses(ItemStack elytra) {
        return elytra.isDamageableItem() ? elytra.getMaxDamage() - elytra.getDamageValue() - 1 : Integer.MAX_VALUE;
    }

    /** The elytra comes off for a chestplate if one is carried, else into the pack; a smash needs a body that is not gliding. */
    static void takeOff(ServerPlayer player) {
        if (wornElytra(player) == null) return;
        var inv = player.getInventory();
        int plate = -1, empty = -1;
        for (int i = 0; i < 36; i++) {
            var stack = inv.getItem(i);
            if (stack.isEmpty()) { if (empty < 0) empty = i; continue; }
            var equippable = stack.get(DataComponents.EQUIPPABLE);
            if (plate < 0 && equippable != null && equippable.slot() == EquipmentSlot.CHEST && !BodyGear.id(stack).equals(ELYTRA)) plate = i;
        }
        int into = plate >= 0 ? plate : empty;
        if (into < 0) throw new BodyActions.Fail("no_room_for_elytra");
        var elytra = player.getItemBySlot(EquipmentSlot.CHEST).copy();
        var other = inv.getItem(into).copy();
        player.setItemSlot(EquipmentSlot.CHEST, other);
        inv.setItem(into, elytra);
        player.stopFallFlying();
        player.containerMenu.broadcastChanges();
    }

    /**
     * The wing-opening press, as the server takes it from a player: the client sends START_FALL_FLYING for a jump pressed while
     * falling, and the server answers with {@code tryToStartFallFlying}. Carpet's jump holds the key in mid air, so no press edge
     * reaches that path; the task makes the call itself (airborne, falling, elytra on).
     */
    static void openWings(ServerPlayer player) {
        if (player.onGround() || player.isFallFlying() || player.getDeltaMovement().y >= 0) return;
        player.tryToStartFallFlying();
    }

    @Override public String name() { return "dive"; }
    @Override public long requestSequence() { return sequence; }

    @Override public String step(ServerPlayer player) {
        if (++ticks > TIMEOUT_TICKS) return "dive_stuck";
        if (ticks == 1) { startX = player.getX(); startZ = player.getZ(); }
        if (follow != null && follow.isAlive() && releasedAt < 0) { tx = follow.getX(); ty = follow.getY(); tz = follow.getZ(); }
        double dx = tx - player.getX(), dz = tz - player.getZ(), gap = Math.hypot(dx, dz);
        double closing = Double.isNaN(lastGap) ? 0 : lastGap - gap;
        lastGap = gap;
        lastX = player.getX(); lastZ = player.getZ();
        jump = false;
        if (releasedAt >= 0) {
            if (strike == null) { holdMace(player); return player.onGround() ? "done" : null; }
            forward = false;
            boolean down = strike.step(player);
            forward = strike.forward() > 0;
            return down || player.onGround() ? "done" : null;
        }
        var view = new DiveLogic.View(player.onGround(), player.isFallFlying(), wornElytra(player) != null,
                count(player, DiveLogic.ROCKET), player.getY() - ty, gap, player.getDeltaMovement().y, Math.max(0, closing));
        var step = dive.next(view);
        if (ticks % TRACE_EVERY == 1 && trace.length() < 4000) {
            trace.append(String.format("%d:%s h%.1f g%.1f vy%.2f vh%.2f p%s; ", ticks, dive.phase().name().charAt(0), view.height(), gap,
                    view.vy(), player.getDeltaMovement().horizontalDistance(), Float.isNaN(step.pitch()) ? "-" : Math.round(step.pitch())));
        }
        if (dive.phase() == DiveLogic.Phase.GIVEN_UP) return dive.why();
        if (step.wear()) putOn(player);
        jump = step.jump();
        if (jump) openWings(player);
        if (!Float.isNaN(step.pitch())) BodyBuild.aim(player, FightLogic.yaw(dx, dz), step.pitch());
        if (step.rocket() && !rocketLit) {
            BodyBuild.selectItem(player, DiveLogic.ROCKET);
            if (player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction()) rocketLit = true;
        }
        if (step.drop()) {
            takeOff(player);
            if (releasedAt < 0) { releasedAt = ticks; releasedHeight = player.getY() - ty; releasedFall = player.fallDistance; }
        }
        if (step.mace()) holdMace(player);
        return null;
    }

    private static int count(ServerPlayer player, String item) {
        var stack = BodyEntity.carried(player, item);
        return stack == null ? 0 : stack.getCount();
    }

    private static void holdMace(ServerPlayer player) {
        if (!MACE.equals(BodyEntity.heldId(player))) BodyBuild.selectItem(player, MACE);
    }

    @Override public BodyRuntime.Controls controls(ServerPlayer player, int tick) {
        if (!jump && !forward) return null;
        return new BodyRuntime.Controls("native-dive", tick, tick, tick + 2, 2, forward ? 1 : 0, 0, 0, 0, jump,
                false, false, false, false, false, false, player.getInventory().getSelectedSlot());
    }

    @Override public Map<String, Object> result(ServerPlayer player) {
        var out = new LinkedHashMap<String, Object>();
        out.put("ticks", ticks);
        out.put("released_at", releasedAt);
        out.put("released_height", Math.round(releasedHeight * 100) / 100.0);
        out.put("released_fall", Math.round(releasedFall * 100) / 100.0);
        out.put("landed_gap", Math.round(Math.hypot(tx - player.getX(), tz - player.getZ()) * 100) / 100.0);
        out.put("flight", dive.flight());
        out.put("health_lost", Math.round((healthBefore - player.getHealth()) * 10) / 10.0);
        out.put("trace", trace.toString());
        if (strike != null) strike.report(out);
        return out;
    }

    @Override public Map<String, Object> failure(ServerPlayer player) {
        var out = new LinkedHashMap<String, Object>();
        out.put("phase", dive.phase().name());
        out.put("why", dive.why());
        out.put("ticks", ticks);
        out.put("height", Math.round((player.getY() - ty) * 100) / 100.0);
        out.put("gap", Math.round(Math.hypot(tx - lastX, tz - lastZ) * 100) / 100.0);
        out.put("trace", trace.toString());
        return out;
    }

    @Override public void stop(ServerPlayer player) {
        if (releasedAt < 0 && wornElytra(player) == null) return;
    }
}
