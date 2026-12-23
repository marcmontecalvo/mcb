package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.AbstractCauldronBlock;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * use_block with a bucket. The bucket does its own eye ray when it is used (BucketItem.use), so the body only aims:
 * at a neighbour's face to pour into an open cell, at the block to waterlog it, at the source to fill an empty bucket.
 * Each aim is checked with the ray the bucket will do before it is used, so it never lands in another cell.
 */
final class BodyBucket {
    private BodyBucket() {}

    static final String EMPTY = "minecraft:bucket", WATER = "minecraft:water_bucket", LAVA = "minecraft:lava_bucket";
    /** Where on a source an eye may look, as offsets from its middle. */
    private static final double[] ACROSS = {0, 0.25, -0.25, 0.44, -0.44};

    /** A cauldron takes a bucket as any used block does. */
    static boolean handles(BlockState at, String item) {
        return (EMPTY.equals(item) || WATER.equals(item) || LAVA.equals(item)) && !(at.getBlock() instanceof AbstractCauldronBlock);
    }

    static Map<String, Object> use(ServerPlayer player, BlockPos pos, String item) {
        var level = player.level();
        var before = level.getBlockState(pos);
        boolean scoop = EMPTY.equals(item);
        Fluid fluid = LAVA.equals(item) ? Fluids.LAVA : Fluids.WATER;
        boolean into = false;
        if (scoop) {
            if (!before.getFluidState().isSource()) throw new BodyActions.Fail("nothing_to_use");
        } else {
            if (before.getFluidState().isSourceOfType(fluid)) throw new BodyActions.Fail("no_effect");
            into = fluid == Fluids.WATER && before.getBlock() instanceof LiquidBlockContainer block
                    && block.canPlaceLiquid(player, level, pos, before, fluid);
            // a torch or a rail is washed away by a bucket: only what a placed block replaces too is poured over
            if (!into && !before.isAir() && !before.canBeReplaced()) throw new BodyActions.Fail("occupied");
        }
        BodyBuild.selectItem(player, item);
        BodyBuild.checkArenaUse(player, pos);
        BodyBuild.checkPermission(player, pos);
        // As for a placed block: grass hides the faces behind it, and a player punches it out first.
        if (!scoop && !into && !before.isAir() && before.getFluidState().isEmpty() && before.getDestroySpeed(level, pos) == 0)
            player.gameMode.destroyBlock(pos);

        float yaw0 = player.getYRot(), pitch0 = player.getXRot();
        boolean sneaking = player.isShiftKeyDown();
        // Sneaking pours past a dry stair or slab instead of into it; standing pours into it.
        player.setShiftKeyDown(!scoop && !into);
        try {
            var hit = aimed(player, pos, scoop, into);
            var result = player.gameMode.useItem(player, level, player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND);
            var after = level.getBlockState(pos);
            boolean done = scoop || after.getFluidState().isSourceOfType(fluid); // water boils away in the Nether
            if (!result.consumesAction() || !done) throw new BodyActions.Fail("no_effect");
            var out = new LinkedHashMap<String, Object>();
            out.put("pos", List.of(pos.getX(), pos.getY(), pos.getZ()));
            out.put("before", BodyBuild.render(before));
            out.put("after", BodyBuild.render(after));
            out.put("collision_boxes", PolicySensor.collisionBoxes(level, pos));
            out.put("face", hit.getDirection().getSerializedName());
            out.put("hit", BodyBuild.vec(hit.getLocation()));
            return out;
        } catch (BodyActions.Fail e) {
            BodyBuild.aim(player, yaw0, pitch0);
            throw e;
        } finally {
            player.setShiftKeyDown(sneaking);
        }
    }

    /** Turns the body until the bucket's own ray meets the cell the way it should; fails with why it cannot. */
    private static BlockHitResult aimed(ServerPlayer player, BlockPos pos, boolean scoop, boolean into) {
        int[] stats = new int[2];
        List<Vec3> points = scoop ? surface(player, pos, stats) : into ? block(player, pos) : beside(player, pos, stats);
        Vec3 eye = player.getEyePosition();
        for (Vec3 at : points) {
            BodyBuild.aim(player, (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z)),
                    PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
            var hit = ray(player, scoop ? ClipContext.Fluid.SOURCE_ONLY : ClipContext.Fluid.NONE);
            if (hit.getType() != HitResult.Type.BLOCK) continue;
            BlockPos meets = scoop || into ? hit.getBlockPos() : hit.getBlockPos().relative(hit.getDirection());
            if (meets.equals(pos)) return hit;
        }
        throw new BodyActions.Fail(stats[0] == 0 ? "out_of_reach" : "no_line_of_sight");
    }

    /** Item.getPlayerPOVHitResult: what the bucket meets when it is used with the body turned as it is. */
    private static BlockHitResult ray(ServerPlayer player, ClipContext.Fluid fluids) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
        return player.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, fluids, player));
    }

    /** The faces of what stands around an open cell that look into it. */
    private static List<Vec3> beside(ServerPlayer player, BlockPos pos, int[] stats) {
        var level = player.level();
        var out = new ArrayList<Vec3>();
        boolean any = false;
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            var state = level.getBlockState(n);
            if (state.canBeReplaced() || state.getCollisionShape(level, n).isEmpty()) continue;
            any = true;
            for (var hit : BodyBuild.hits(player, n, List.of(d.getOpposite()), true, stats)) out.add(hit.getLocation());
        }
        if (!any) throw new BodyActions.Fail("no_support_face");
        return out;
    }

    /** The block to fill, nearest point first; fails as any used block does. */
    private static List<Vec3> block(ServerPlayer player, BlockPos pos) {
        return List.of(BodyBuild.nearestHit(player, pos).getLocation());
    }

    /** Points on and in the source, its surface first. */
    private static List<Vec3> surface(ServerPlayer player, BlockPos pos, int[] stats) {
        Vec3 eye = player.getEyePosition();
        double top = player.level().getFluidState(pos).getHeight(player.level(), pos) - 0.01;
        var out = new ArrayList<Vec3>();
        for (double y : new double[] {top, 0.5, 0.2}) {
            for (double x : ACROSS) for (double z : ACROSS) out.add(new Vec3(pos.getX() + 0.5 + x, pos.getY() + y, pos.getZ() + 0.5 + z));
        }
        out.removeIf(p -> eye.distanceTo(p) > player.blockInteractionRange());
        stats[0] = out.size();
        return out;
    }
}
