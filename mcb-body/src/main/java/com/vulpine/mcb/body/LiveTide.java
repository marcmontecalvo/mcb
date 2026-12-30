package com.vulpine.mcb.body;

import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** One ride of a live body: the {@link TideMotor} with the level's water round it and the player's hands on the trident. */
final class LiveTide {
    /** Half the width of the way that nobody may swim in while the body spins down it. */
    private static final double BERTH = 1.5;
    private final TideMotor motor;
    private final Supplier<RouteGeometry.Reader> facts;

    LiveTide(TideMotor motor, Supplier<RouteGeometry.Reader> facts) {
        this.motor = motor;
        this.facts = facts;
    }

    boolean active() { return motor.active(); }

    Map<String, Object> status() { return motor.status(); }

    void stop(String reason, ServerPlayer p) {
        motor.stop(reason);
        if (p != null) new Hands(p, null).lower();
    }

    /** One tick of it: the keys for the body's next move; what the hands do is done now. */
    BodyRuntime.Controls tick(ServerPlayer p, int tick) {
        var v = p.getDeltaMovement();
        var hands = new Hands(p, null);
        var in = motor.tick(new TideMotor.Body(p.getX(), p.getY(), p.getZ(), v.x, v.y, v.z, p.getYRot(), p.getXRot(), p.onGround(),
                p.isInWater()), new RouteGeometry(facts.get()), hands);
        if (!motor.active()) hands.lower();
        return new BodyRuntime.Controls("native-tide", tick, tick, tick + 2, 2, in.forward(), 0, in.turn(), in.tilt(), in.jump(), false,
                in.forward() > 0, false, false, false, false, p.getInventory().getSelectedSlot());
    }

    /** The player's hands on its best Riptide trident; {@code foe} is whom it is thrown at, or null for a ride. */
    record Hands(ServerPlayer p, LivingEntity foe) implements Surger.Hands {
        @Override public void look(double yaw, double pitch) { BodyBuild.aim(p, (float) yaw, (float) pitch); }

        /** The Riptide level of that trident, 0 for none. */
        int level() {
            int slot = best();
            return slot < 0 ? 0 : RiptideTask.level(p, p.getInventory().getItem(slot));
        }

        @Override
        public boolean draw() {
            int slot = best();
            if (slot < 0) return false;
            if (p.isUsingItem()) p.stopUsingItem(); // a shield
            BodyBuild.selectSlot(p, slot);
            p.gameMode.useItem(p, p.level(), p.getMainHandItem(), InteractionHand.MAIN_HAND);
            return using();
        }

        @Override public int drawn() { return using() ? Math.max(1, p.getTicksUsingItem()) : 0; }

        @Override
        public boolean loose() {
            if (!using()) return false;
            p.releaseUsingItem();
            return p.isAutoSpinAttack();
        }

        @Override public void lower() { if (using()) p.stopUsingItem(); }

        /** Whoever is met on the way is struck and stops the body: a teammate, a pet, a dolphin. */
        @Override
        public boolean clear(double yaw, double reach) {
            double rad = Math.toRadians(yaw), dx = -Math.sin(rad), dz = Math.cos(rad);
            var box = p.getBoundingBox().expandTowards(dx * reach, 0, dz * reach).inflate(BERTH);
            return p.level().getEntitiesOfClass(LivingEntity.class, box, e -> e != p && e != foe && e.isAlive() && !e.isSpectator()).stream().noneMatch(e -> {
                double x = e.getX() - p.getX(), z = e.getZ() - p.getZ();
                return x * dx + z * dz > 0 && Math.abs(x * dz - z * dx) < BERTH;
            });
        }

        private boolean using() { return p.isUsingItem() && RiptideTask.level(p, p.getUseItem()) > 0; }

        /** The slot of the strongest Riptide trident, the least worn of equals. */
        private int best() {
            int slot = -1, level = 0, left = 0;
            for (int i = 0; i < 36; i++) {
                ItemStack stack = p.getInventory().getItem(i);
                int found = RiptideTask.level(p, stack), uses = stack.getMaxDamage() - stack.getDamageValue();
                if (found > level || found == level && level > 0 && uses > left) {
                    slot = i;
                    level = found;
                    left = uses;
                }
            }
            return slot;
        }
    }
}
