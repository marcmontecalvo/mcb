package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** The chests, barrels and shulker boxes that stand in the loaded world. Server thread. */
final class LiveChests {
    private LiveChests() {}

    /** The chest, barrel or shulker box a player has open, and its slots (both halves' of a double chest). */
    record Open(Cell cell, int slots) {}

    /** How far off a menu's box may stand: a player reaches less, also in creative. */
    private static final int REACH = 10;

    static Optional<Open> open(ServerPlayer player) {
        var box = player.containerMenu.slots.isEmpty() ? null : player.containerMenu.getSlot(0).container;
        if (box == null) return Optional.empty();
        var level = player.level();
        var at = new Cell(player.getBlockX(), player.getBlockY(), player.getBlockZ());
        return near(level, new Box(at, at), REACH).stream().sorted()
                .filter(c -> level.getBlockEntity(new BlockPos(c.x(), c.y(), c.z())) instanceof Container one
                        && (one == box || box instanceof CompoundContainer both && both.contains(one)))
                .findFirst().map(c -> new Open(c, box.getContainerSize()));
    }

    /** Those within {@code blocks} (straight line) of {@code place}, in no order. No chunk is loaded for it. */
    static List<Cell> near(ServerLevel level, Box place, int blocks) {
        var found = new ArrayList<Cell>();
        for (int x = place.min().x() - blocks >> 4; x <= place.max().x() + blocks >> 4; x++) {
            for (int z = place.min().z() - blocks >> 4; z <= place.max().z() + blocks >> 4; z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                chunk.getBlockEntities().forEach((pos, entity) -> {
                    if (!(entity instanceof ChestBlockEntity || entity instanceof BarrelBlockEntity || entity instanceof ShulkerBoxBlockEntity)) return;
                    var cell = new Cell(pos.getX(), pos.getY(), pos.getZ());
                    if (place.near(cell, blocks)) found.add(cell);
                });
            }
        }
        return found;
    }
}