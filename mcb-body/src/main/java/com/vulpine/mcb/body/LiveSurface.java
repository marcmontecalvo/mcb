package com.vulpine.mcb.body;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** The loaded ground of a dimension for GET /surface, painted by {@link SurfaceMap}. It loads no chunk. */
final class LiveSurface {
    private static final int ANSWER_S = 2;
    /** The brightness of the shades LOW, NORMAL and HIGH, out of 255 (the game's own). */
    private static final List<Integer> SHADES = List.of(180, 220, 255);
    private static final int COLORS = 64;

    private LiveSurface() {}

    /** The answer to a query, from the HTTP thread: the server thread paints it. Null when the server is too busy. */
    static Map<String, Object> answer(MinecraftServer server, Map<String, String> query) {
        var area = SurfaceMap.Area.read(query);
        var picture = server.submit(() -> paint(server, area));
        try {
            return picture.get(ANSWER_S, TimeUnit.SECONDS);
        } catch (TimeoutException busy) {
            picture.cancel(false);
            return null;
        } catch (ExecutionException failed) {
            throw failed.getCause() instanceof RuntimeException cause ? cause : new IllegalStateException(failed.getCause());
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static Map<String, Object> paint(MinecraftServer server, SurfaceMap.Area area) {
        var level = LiveWorlds.level(server, area.dimension());
        var cells = SurfaceMap.paint(area, new Loaded(level, area.y()));
        var colors = new ArrayList<Integer>();
        for (int id = 0; id < COLORS; id++) colors.add(MapColor.byId(id).col);
        var out = new LinkedHashMap<String, Object>();
        out.put("schema_version", 1);
        out.put("dimension", LiveWorlds.name(level));
        out.put("x", area.x());
        out.put("z", area.z());
        out.put("cells", area.cells());
        out.put("step", area.step());
        out.put("colors", colors);
        out.put("shades", SHADES);
        out.put("data", Base64.getEncoder().encodeToString(cells));
        return out;
    }

    /** The loaded columns of a level; {@code eye}: the height looked down from, null for the sky. */
    private static final class Loaded implements SurfaceMap.Columns {
        private final ServerLevel level;
        private final Integer eye;
        private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        private LevelChunk chunk;
        private int chunkX, chunkZ;
        private boolean looked;

        Loaded(ServerLevel level, Integer eye) {
            this.level = level;
            this.eye = eye;
        }

        @Override
        public SurfaceMap.Column at(int x, int z) {
            if (!looked || chunkX != x >> 4 || chunkZ != z >> 4) {
                chunkX = x >> 4;
                chunkZ = z >> 4;
                chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                looked = true;
            }
            if (chunk == null) return null;
            int bottom = level.getMinY();
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
            if (eye != null) y = Math.min(y, eye);
            for (; y >= bottom; y--) {
                var state = chunk.getBlockState(at.set(x, y, z));
                var color = state.getMapColor(level, at);
                if (color == MapColor.NONE) continue;  // air, glass and the like
                return new SurfaceMap.Column(color.id, y, depth(state, x, y, z, bottom));
            }
            return null;
        }

        private int depth(BlockState top, int x, int y, int z, int bottom) {
            int depth = 0;
            for (var state = top; !state.getFluidState().isEmpty(); state = chunk.getBlockState(at.set(x, --y, z))) {
                depth++;
                if (y <= bottom || depth > 10) break;
            }
            return depth;
        }
    }
}
