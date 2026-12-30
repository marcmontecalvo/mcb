package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;

import java.util.ArrayList;
import java.util.List;

/** The chests, barrels and shulker boxes that stand in the loaded world. Server thread. */
final class LiveChests {
    private LiveChests() {}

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