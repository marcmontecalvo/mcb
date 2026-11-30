package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldView;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/** The server's dimensions as jobs see them: each a live {@link LiveWorld} and its {@link WorldWatch} change feed. */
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

    @Override
    public WorldFeed feed(String dimension) {
        var level = level(server, dimension);
        var view = new LiveWorld(level);
        return new WorldFeed() {
            @Override public WorldView world() { return view; }

            @Override
            public Watch watch(Box box, WorldChanges changes) {
                return WorldWatch.watch(level, box, changes);
            }
        };
    }
}
