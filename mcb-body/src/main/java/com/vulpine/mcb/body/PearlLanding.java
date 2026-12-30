package com.vulpine.mcb.body;

import com.vulpine.mcb.core.combat.Pearls;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.List;

/**
 * Where an escape's pearl would actually come down (the world, not open ground): the throw is flown tick by tick against
 * the blocks, and only a landing with room to stand, dry ground under it and a real lead on every foe is taken. A
 * pearl that hits a wall puts the thrower inside it (suffocation), so a player looks for open ground to throw at.
 */
final class PearlLanding {
    private PearlLanding() {}

    /** Yaw offsets from straight away from the foe, tried nearest to straight first. */
    private static final float[] TURNS = {0, 20, -20, 40, -40, 65, -65, 90, -90, 120, -120};
    private static final float[] PITCHES = {-45, -35, -25, -15, -5, 5, 15, 25, 35, 45};
    /**
     * How long a throw may fly: the farthest one over level ground takes 60 ticks. One off a cliff comes down long after
     * the foes have struck, and pulls the body away from what it does by then.
     */
    private static final int MAX_TICKS = 70;
    /** How far under the landing a floor must be for the fall to be harmless. */
    private static final double FLOOR_REACH = 3;

    record Shot(float yaw, float pitch, Vec3 lands) {}

    /** The best safe throw, or null when no look puts the pearl down safely at least {@code gain} blocks past the foes. */
    static Shot choose(ServerPlayer player, List<LivingEntity> foes, float away, double gain) {
        double have = Double.POSITIVE_INFINITY;
        for (var foe : foes) have = Math.min(have, Math.hypot(foe.getX() - player.getX(), foe.getZ() - player.getZ()));
        Shot best = null;
        double bestLead = have + gain;
        for (float turn : TURNS) {
            for (float pitch : PITCHES) {
                float yaw = away + turn;
                var arc = fly(player, yaw, pitch);
                if (arc == null) continue;
                Vec3 lands = arc.stand();
                if (!safe(player, lands) || !safe(player, arc.hit())) continue;
                double lead = Double.POSITIVE_INFINITY;
                for (var foe : foes) lead = Math.min(lead, Math.hypot(foe.getX() - lands.x, foe.getZ() - lands.z));
                if (lead > bestLead) {
                    bestLead = lead;
                    best = new Shot(yaw, pitch, lands);
                }
            }
        }
        return best;
    }


    private static final float[] CLOSE_PITCHES = {-55, -50, -45, -40, -35, -30, -25, -20, -15, -10, -5, 0, 5, 10, 15, 20, 25, 30};
    private static final float[] CLOSE_TURNS = {0, 6, -6, 12, -12, 20, -20, 35, -35};

    /**
     * The safe throw that lands the body nearest a standoff short of the foe at ({@code fx}, {@code fz}), looks fanned
     * around the line to it and each flown against the real blocks; null when none comes down safely at least
     * {@link PearlCloseLogic#MIN_GAIN} blocks nearer than the body stands.
     */
    static Shot close(ServerPlayer player, double fx, double fz) {
        double distance = Math.hypot(fx - player.getX(), fz - player.getZ());
        float toward = FightLogic.yaw(fx - player.getX(), fz - player.getZ());
        Shot best = null;
        double bestGap = Double.POSITIVE_INFINITY;
        for (float turn : CLOSE_TURNS) {
            for (float pitch : CLOSE_PITCHES) {
                float yaw = toward + turn;
                var arc = fly(player, yaw, pitch);
                if (arc == null) continue;
                Vec3 lands = arc.stand();
                double gap = Math.hypot(fx - lands.x, fz - lands.z);
                if (!PearlCloseLogic.better(distance, gap, bestGap)) continue;
                if (!safe(player, lands) || !safe(player, arc.hit())) continue;
                bestGap = gap;
                best = new Shot(yaw, pitch, lands);
            }
        }
        return best;
    }

    /**
     * Where a flown pearl struck ({@code hit}) and where it stood the tick before ({@code stand}): the game teleports
     * the thrower to the standing point, not the surface it struck, so both must have room.
     */
    record Arc(Vec3 stand, Vec3 hit) {}

    /** The arc of the pearl thrown with this look, or null when it never strikes within its flight. */
    static Arc fly(ServerPlayer player, float yaw, float pitch) {
        var level = player.level();
        var carried = player.getKnownMovement();
        double[] v = Pearls.launch(yaw, pitch, new double[] {carried.x, carried.y, carried.z}, player.onGround());
        double vx = v[0], vy = v[1], vz = v[2];
        Vec3 at = player.getEyePosition().add(0, -Pearls.SPAWN_BELOW_EYE, 0);
        for (int tick = 0; tick < MAX_TICKS; tick++) {
            vy = (vy - Pearls.GRAVITY) * Pearls.DRAG;
            vx *= Pearls.DRAG;
            vz *= Pearls.DRAG;
            Vec3 next = at.add(vx, vy, vz);
            var hit = level.clip(new ClipContext(at, next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.MISS) return new Arc(at, hit.getLocation());
            if (next.y < level.getMinY()) return null;
            at = next;
        }
        return null;
    }

    /** Whether a body put at {@code lands} has room, ground close under it and no water or lava to come down in. */
    static boolean safe(ServerPlayer player, Vec3 lands) {
        var level = player.level();
        var box = player.getBoundingBox().move(lands.subtract(player.position()));
        if (!level.noCollision(player, box)) return false;
        var floor = level.clip(new ClipContext(lands, lands.add(0, -FLOOR_REACH, 0), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.ANY, player));
        if (floor.getType() == HitResult.Type.MISS) return false;
        // The game shifts a landing a block or so to make the body fit (a measured landing ended 0.8 off the flown
        // one, in a pond), so the ground around it must be dry too.
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!dry(player, lands.add(dx, 0, dz))) return false;
            }
        }
        return true;
    }

    /** No water or lava in the body's two blocks at {@code at}, nor in the surface a drop from there ends on. */
    private static boolean dry(ServerPlayer player, Vec3 at) {
        var level = player.level();
        var feet = BlockPos.containing(at);
        if (!level.getFluidState(feet).isEmpty() || !level.getFluidState(feet.above()).isEmpty()) return false;
        var floor = level.clip(new ClipContext(at, at.add(0, -FLOOR_REACH, 0), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.ANY, player));
        if (floor.getType() == HitResult.Type.MISS) return true;
        return level.getFluidState(BlockPos.containing(floor.getLocation().add(0, -1e-3, 0))).isEmpty()
                && level.getFluidState(BlockPos.containing(floor.getLocation())).isEmpty();
    }
}
