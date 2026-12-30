package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.SectionScan;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.function.Function;

/**
 * The server's dimensions as jobs see them: each a live {@link LiveWorld}, its {@link WorldWatch} change feed, what
 * lives and lies in it ({@link LiveEntities}) and the search for blocks of a kind ({@link LiveSections}).
 */
final class LiveWorlds implements ServerJobs.Worlds {
    private final MinecraftServer server;
    private final Function<ServerPlayer, String> bodyIdOf;

    /** {@code bodyIdOf}: which body a player is, null for a real player. */
    LiveWorlds(MinecraftServer server, Function<ServerPlayer, String> bodyIdOf) {
        this.server = server;
        this.bodyIdOf = bodyIdOf;
    }

    /** The id of a level's dimension, {@code minecraft:overworld}. */
    static String name(Level level) {
        return level.dimension().identifier().toString();
    }

    /** The level a dimension id names ({@code minecraft:the_nether}); null names the overworld. */
    static ServerLevel level(MinecraftServer server, String dimension) {
        if (dimension == null) return server.overworld();
        for (var level : server.getAllLevels()) {
            if (name(level).equals(dimension)) return level;
        }
        throw new IllegalArgumentException("unknown_dimension: " + dimension);
    }

    /** The portals the game has on record near {@code centre}, as it looks for one to link to: chunks that are not loaded are asked, too. */
    java.util.List<com.vulpine.mcb.core.world.Cell> portals(String dimension, com.vulpine.mcb.core.world.Cell centre, int reach) {
        var level = level(server, dimension);
        var at = new net.minecraft.core.BlockPos(centre.x(), centre.y(), centre.z());
        var known = level.getPoiManager();
        known.ensureLoadedAndValid(level, at, reach);
        return known.getInSquare(type -> type.is(net.minecraft.world.entity.ai.village.poi.PoiTypeIds.NETHER_PORTAL), at, reach,
                        net.minecraft.world.entity.ai.village.poi.PoiManager.Occupancy.ANY)
                .map(one -> new com.vulpine.mcb.core.world.Cell(one.getPos().getX(), one.getPos().getY(), one.getPos().getZ())).toList();
    }

    @Override
    public WorldFeed feed(String dimension) {
        var level = level(server, dimension);
        var view = new LiveWorld(level);
        var living = new LiveEntities(level, bodyIdOf);
        var scan = new SectionScan(new LiveSections(level));
        String name = name(level);
        return new WorldFeed() {
            @Override public String dimension() { return name; }
            @Override public WorldView world() { return view; }
            @Override public EntityView entities() {
                return new EntityView() {
                    @Override public java.util.List<com.vulpine.mcb.core.world.Entity> near(double x, double y, double z, double radius) {
                        return living.near(x, y, z, radius, null);
                    }

                    @Override public java.util.List<com.vulpine.mcb.core.item.Fixture> fixtures(com.vulpine.mcb.core.world.Cell c) {
                        return BodyFixture.in(level, c, view.state(c) != null);
                    }
                };
            }
            @Override public DropView drops() {
                return new DropView() {
                    @Override public java.util.List<Drop> near(double x, double y, double z, double radius) {
                        return living.drops(x, y, z, radius);
                    }

                    @Override public int despawnTicks() {
                        return living.despawnTicks();
                    }
                };
            }
            @Override public WorldScan scan() { return scan; }

            @Override
            public Watch watch(Box box, WorldChanges changes) {
                return WorldWatch.watch(level, box, changes);
            }

            @Override
            public Watch hold(Box box) {
                return SiteChunks.hold(level, box);
            }
        };
    }
}
