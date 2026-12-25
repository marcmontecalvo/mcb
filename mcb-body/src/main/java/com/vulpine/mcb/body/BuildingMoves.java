package com.vulpine.mcb.body;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Companion moves (edits "doors" / "vines" of a plan request): how the planner and the motor see
 * wooden doors, fence gates and vines, and the body opening doors on its way.
 * - A wooden door, fence gate or trapdoor reads as passable: the body opens it when it comes
 *   within reach, the way a player walks through (iron doors need their switch: {@link LiveDoors}, which also opens the trapdoors it climbs through).
 * - Without vines, a vine cell reads as plain air: it is never climbed (ladders and scaffolding are).
 * A closed trapdoor at the top of its cell reads as the open slab (see HandOpened); one at the bottom is floor and
 * is walked over shut.
 * A door the body opened is closed behind it, as a player keeps mobs out (closeBehind).
 */
final class BuildingMoves {
    private BuildingMoves() {}

    private static final Set<String> VINES = Set.of("minecraft:vine", "minecraft:twisting_vines",
            "minecraft:twisting_vines_plant", "minecraft:weeping_vines", "minecraft:weeping_vines_plant",
            "minecraft:cave_vines", "minecraft:cave_vines_plant");
    private static final double OPEN_REACH = 1.5; // opened once the body is this close
    /** Doors each body opened, and whether it has been in the doorway since. */
    private static final Map<UUID, Map<BlockPos, Boolean>> OPENED = new HashMap<>();

    static boolean opensByHand(String block) {
        return HandOpened.opensByHand(block);
    }

    static Map<String, Object> view(Map<String, Object> cell, boolean doors, boolean vines) {
        if (cell == null) return null;
        Object block = cell.get("block");
        if (doors && block instanceof String b && opensByHand(b)) return HandOpened.opened(cell);
        if (!vines && VINES.contains(block)) {
            var air = new HashMap<>(cell);
            air.put("block", "minecraft:air");
            return air;
        }
        return cell;
    }

    /** Open closed wooden doors and fence gates around the body's feet and head. */
    static void openNear(ServerPlayer player) {
        openNear(player, Set.of());
    }

    /**
     * As {@link #openNear(ServerPlayer)}, leaving shut the doors the walk's owner keeps shut (WalkRules.keepShut): either
     * half of a door may be the listed cell, and the navigator planned around the door as a wall.
     */
    static void openNear(ServerPlayer player, Set<BlockPos> keepShut) {
        var level = player.level();
        BlockPos feet = player.blockPosition();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = 0; dy <= 1; dy++) {
            BlockPos pos = feet.offset(dx, dy, dz);
            BlockState state = level.getBlockState(pos);
            String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            if (!state.hasProperty(BlockStateProperties.OPEN)
                    || !wantsOpening(id, state.getValue(BlockStateProperties.OPEN), keepShut.contains(pos)))
                continue;
            if ((state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                    && keepShut.contains(state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)
                        == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER ? pos.above() : pos.below())))
                continue;
            if (player.position().distanceTo(Vec3.atBottomCenterOf(pos)) > OPEN_REACH || overLadder(level, pos, state)) continue;
            state.useWithoutItem(level, player, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
            opened(player, pos);
        }
    }

    /** The body opened it: it is shut behind it. */
    static void opened(ServerPlayer player, BlockPos pos) {
        OPENED.computeIfAbsent(player.getUUID(), k -> new HashMap<>()).put(pos.immutable(), false);
    }

    /** A trapdoor a body may climb through is opened for that alone ({@link LiveDoors}), not by one that goes by. */
    private static boolean overLadder(net.minecraft.world.level.Level level, BlockPos pos, BlockState state) {
        if (!(state.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock)) return false;
        BlockState below = level.getBlockState(pos.below());
        return below.is(net.minecraft.world.level.block.Blocks.LADDER)
                && below.getValue(BlockStateProperties.HORIZONTAL_FACING) == state.getValue(BlockStateProperties.HORIZONTAL_FACING);
    }

    /** A body opens a closed hand-opened cell the walk's owner does not keep shut. */
    static boolean wantsOpening(String id, boolean open, boolean keptShut) {
        return HandOpened.wantsOpening(id, open, keptShut);
    }

    /** Close each door this body opened once it has walked through and out of the doorway. */
    static void closeBehind(ServerPlayer player) {
        var doors = OPENED.get(player.getUUID());
        if (doors == null) return;
        var level = player.level();
        var box = player.getBoundingBox();
        for (var it = doors.entrySet().iterator(); it.hasNext(); ) {
            var door = it.next();
            BlockPos pos = door.getKey();
            BlockState state = level.getBlockState(pos);
            boolean open = state.hasProperty(BlockStateProperties.OPEN) && state.getValue(BlockStateProperties.OPEN);
            // Either half of a door may be the one recorded: the doorway spans the cell below and above.
            var doorway = new AABB(pos.getX(), pos.getY() - 1, pos.getZ(), pos.getX() + 1, pos.getY() + 2, pos.getZ() + 1);
            switch (HandOpened.behind(open, box.intersects(doorway), door.getValue(),
                    player.position().distanceTo(Vec3.atBottomCenterOf(pos)))) {
                case FORGET -> it.remove();
                case IN_DOORWAY -> door.setValue(true);
                case WAIT -> { }
                case CLOSE -> {
                    state.useWithoutItem(level, player, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
                    it.remove();
                }
            }
        }
        if (doors.isEmpty()) OPENED.remove(player.getUUID());
    }
}
