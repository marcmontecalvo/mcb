package com.vulpine.mcb.body;

import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.Heightmap;

/** One flight of a live body: the {@link GlideMotor} with the level's sky and ground under it and the player's hands. */
final class LiveFlight {
    private final GlideMotor motor;
    private final Supplier<RouteGeometry.Reader> facts;

    LiveFlight(GlideMotor motor, Supplier<RouteGeometry.Reader> facts) {
        this.motor = motor;
        this.facts = facts;
    }

    /** Whether it still moves the body; a stopped flight does until it is down. */
    boolean driving() { return motor.driving(); }

    /** In the air, and past breaking off. */
    boolean committed() { return motor.committed(); }

    boolean active() { return motor.active(); }

    void stop(String reason) { motor.stop(reason); }

    Map<String, Object> status() { return motor.status(); }

    /** One tick of it: the keys for the body's next move, what it wears or lights is done now. */
    BodyRuntime.Controls tick(ServerPlayer p, int tick) {
        var v = p.getDeltaMovement();
        var in = motor.tick(new GlideMotor.Body(p.getX(), p.getY(), p.getZ(), v.x, v.y, v.z, p.getYRot(), p.getXRot(), p.onGround(),
                p.isInWater(), p.isFallFlying()), sky((ServerLevel) p.level()), facts.get(), new Hands(p));
        if (in.jump()) DiveTask.openWings(p);
        return new BodyRuntime.Controls("native-flight", tick, tick, tick + 2, 2, 0, 0, in.turn(), in.tilt(), in.jump(), false,
                false, false, false, false, false, p.getInventory().getSelectedSlot());
    }

    /** The level's own heightmap of what stops a body or holds a fluid; a chunk that is not loaded is not known. */
    static Skyline sky(ServerLevel level) {
        return new Skyline() {
            @Override public int top(int x, int z) {
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                return chunk == null ? UNKNOWN : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
            }

            /** The one map counts fluids and the other does not: where they differ the column ends in one. */
            @Override public boolean fluid(int x, int z) {
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                return chunk != null && chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) > chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, x & 15, z & 15);
            }
        };
    }

    /** What the body has to fly with: its best elytra, worn or carried, and the rockets that do not burst. */
    static FlightPlanner.Wings wings(ServerPlayer p) {
        var worn = DiveTask.wornElytra(p);
        int slot = worn == null ? DiveTask.bestElytra(p) : -1;
        if (worn == null && slot < 0) return FlightPlanner.Wings.NONE;
        return new FlightPlanner.Wings(DiveTask.uses(worn != null ? worn : p.getInventory().getItem(slot)), rockets(p));
    }

    private static int rockets(ServerPlayer p) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (plain(p.getInventory().getItem(i))) n += p.getInventory().getItem(i).getCount();
        return n;
    }

    /** A rocket with a star in it hurts who lights it. */
    private static boolean plain(ItemStack stack) {
        if (!stack.is(Items.FIREWORK_ROCKET)) return false;
        var fireworks = stack.get(DataComponents.FIREWORKS);
        return fireworks == null || fireworks.explosions().isEmpty();
    }

    private record Hands(ServerPlayer p) implements GlideMotor.Hands {
        @Override
        public boolean wear() {
            if (DiveTask.wornElytra(p) == null && DiveTask.bestElytra(p) >= 0) DiveTask.putOn(p);
            return DiveTask.wornElytra(p) != null;
        }

        /** Armour goes back on for the elytra; with none carried the wings stay on, as they do no harm. */
        @Override
        public void shed() {
            for (int i = 0; i < 36; i++) {
                var equippable = p.getInventory().getItem(i).get(DataComponents.EQUIPPABLE);
                if (equippable == null || equippable.slot() != EquipmentSlot.CHEST || p.getInventory().getItem(i).is(Items.ELYTRA)) continue;
                DiveTask.takeOff(p);
                return;
            }
        }

        @Override public int rockets() { return LiveFlight.rockets(p); }

        @Override
        public boolean light() {
            for (int i = 0; i < 36; i++) {
                if (!plain(p.getInventory().getItem(i))) continue;
                BodyBuild.selectSlot(p, i);
                return p.gameMode.useItem(p, p.level(), p.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction();
            }
            return false;
        }
    }
}
