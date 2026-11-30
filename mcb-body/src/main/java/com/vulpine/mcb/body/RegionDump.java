package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;

/**
 * {@code region_dump}: the live blockstates and container contents of a box in the lab's stage-file shape
 * ({@code src/mclab/build_checkpoint.py}: {@code cells [[x,y,z,state]]}, {@code containers [{pos, contents{item:n}}]}),
 * so saving a stage reads the world, not a Python memory of it. Cells go out in parts ({@code region_dump_part}) so no
 * event grows large; {@code region_dump_done} closes the dump with the counts and the containers. Cells in chunks that
 * are not loaded are left out (counted as {@code unloaded}) and never loaded. One server tick.
 */
final class RegionDump {
    private RegionDump() {}

    /** A site box is about 7,000 cells; this is 16 of them. */
    static final int MAX_CELLS = 131_072;
    static final int PART_CELLS = 2_048;
    static final int MAX_EXTRA = 256;

    static void run(MinecraftServer server, JsonObject request, long sequence, BiConsumer<String, Map<String, Object>> emit) {
        try {
            var box = box(request.get("box"));
            if (box.volume() > MAX_CELLS) throw new IllegalArgumentException("too_large");
            var extra = extra(request.get("containers"));
            String dimension = request.has("dimension") ? request.get("dimension").getAsString() : null;
            var level = LiveWorlds.level(server, dimension);
            var world = new LiveWorld(level);

            var positions = new LinkedHashSet<Cell>();
            for (int x = box.min().x(); x <= box.max().x(); x++)
                for (int y = box.min().y(); y <= box.max().y(); y++)
                    for (int z = box.min().z(); z <= box.max().z(); z++) positions.add(new Cell(x, y, z));
            positions.addAll(extra); // supply chests stand outside the site, as in build_checkpoint.snapshot

            var cells = new ArrayList<List<Object>>();
            var containers = new ArrayList<Map<String, Object>>();
            int unloaded = 0;
            for (var cell : positions) {
                String state = world.state(cell);
                if (state == null) { unloaded++; continue; }
                cells.add(List.of(cell.x(), cell.y(), cell.z(), state));
                var contents = contents(level, cell);
                if (contents != null) containers.add(Map.of("pos", JobPayload.cellList(cell), "contents", contents));
            }
            var parts = parts(cells, PART_CELLS);
            for (int i = 0; i < parts.size(); i++) {
                emit.accept("region_dump_part", Map.of("request_sequence", sequence, "part", i,
                        "parts", parts.size(), "cells", parts.get(i)));
            }
            var done = new LinkedHashMap<String, Object>();
            done.put("request_sequence", sequence);
            done.put("box", List.of(JobPayload.cellList(box.min()), JobPayload.cellList(box.max())));
            done.put("dimension", level.dimension().identifier().toString());
            done.put("parts", parts.size());
            done.put("cells", cells.size());
            done.put("unloaded", unloaded);
            done.put("containers", containers);
            emit.accept("region_dump_done", done);
        } catch (RuntimeException error) {
            String reason = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
            int colon = reason.indexOf(':');
            emit.accept("region_dump_failed", Map.of("request_sequence", sequence,
                    "reason", colon < 0 ? reason : reason.substring(0, colon)));
        }
    }

    /** Consecutive runs of at most {@code size}; at least one part, so an all-unloaded box still ends in one part. */
    static <T> List<List<T>> parts(List<T> items, int size) {
        var out = new ArrayList<List<T>>();
        for (int i = 0; i < items.size(); i += size) out.add(List.copyOf(items.subList(i, Math.min(items.size(), i + size))));
        if (out.isEmpty()) out.add(List.of());
        return out;
    }

    /** {@code [[x0,y0,z0],[x1,y1,z1]]}, corners in any order. */
    static Box box(JsonElement raw) {
        if (raw == null || !raw.isJsonArray() || raw.getAsJsonArray().size() != 2) throw new IllegalArgumentException("bad_request: box");
        var a = raw.getAsJsonArray();
        return Box.of(cell(a.get(0)), cell(a.get(1)));
    }

    private static List<Cell> extra(JsonElement raw) {
        if (raw == null) return List.of();
        if (!raw.isJsonArray() || raw.getAsJsonArray().size() > MAX_EXTRA) throw new IllegalArgumentException("bad_request: containers");
        var out = new ArrayList<Cell>();
        for (var e : raw.getAsJsonArray()) out.add(cell(e));
        return out;
    }

    private static Cell cell(JsonElement raw) {
        if (raw == null || !raw.isJsonArray()) throw new IllegalArgumentException("bad_request: position");
        JsonArray a = raw.getAsJsonArray();
        if (a.size() != 3) throw new IllegalArgumentException("bad_request: position");
        int[] v = new int[3];
        for (int i = 0; i < 3; i++) v[i] = BodyRuntime.exactInt(a.get(i), "bad_request: position");
        return new Cell(v[0], v[1], v[2]);
    }

    /** Item totals of a chest, barrel or shulker box (the containers a stage restores), else null. */
    private static Map<String, Integer> contents(ServerLevel level, Cell cell) {
        var entity = level.getBlockEntity(new BlockPos(cell.x(), cell.y(), cell.z()));
        if (!(entity instanceof ChestBlockEntity || entity instanceof BarrelBlockEntity || entity instanceof ShulkerBoxBlockEntity))
            return null;
        var container = (Container) entity;
        var out = new TreeMap<String, Integer>();
        for (int i = 0; i < container.getContainerSize(); i++) {
            var stack = container.getItem(i);
            if (!stack.isEmpty()) out.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
        }
        return out;
    }
}
