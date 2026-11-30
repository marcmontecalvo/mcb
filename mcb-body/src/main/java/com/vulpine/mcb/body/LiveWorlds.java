package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/** The server's dimensions as jobs see them: a live {@link WorldView} and the {@link WorldWatch} change feed. */
final class LiveWorlds implements ServerJobs.Worlds {
    private final MinecraftServer server;

    LiveWorlds(MinecraftServer server) { this.server = server; }

    /** The level a dimension id names ({@code minecraft:the_nether}); null names the overworld. */
    static ServerLevel level(MinecraftServer server, String dimension) {
        if (dimension == null) return server.overworld();
        for (var level : server.getAllLevels()) {
            if (level.dimension().identifier().toString().equals(dimension)) return level;
        }
        throw new IllegalArgumentException("unknown_dimension: " + dimension);
    }

    @Override public WorldView view(String dimension) { return new LiveWorld(level(server, dimension)); }

    @Override
    public AutoCloseable watch(String dimension, Box box, WorldChanges changes) {
        return WorldWatch.watch(level(server, dimension), box, changes);
    }
}
