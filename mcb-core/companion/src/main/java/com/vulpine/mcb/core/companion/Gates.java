package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.function.Function;

/**
 * What a job that goes from one dimension to another needs: the portals bodies know, and each dimension as it is.
 *
 * @param yard what it takes to build one; null where nobody does
 */
public record Gates(PortalBook book, Function<String, Side> sides, Yard yard) {
    /** One dimension: its blocks, and where those of a kind are. */
    public record Side(WorldView world, WorldScan scan) {}

    /**
     * What it takes to build a portal.
     *
     * @param worlds   the dimensions as a job works in them
     * @param builds   the build job, which one that builds a portal runs on its own body
     * @param standing which portals the game has on record, loaded or not: only to know whether one was there before a body came
     */
    public record Yard(Function<String, WorldFeed> worlds, JobFactory builds, Standing standing) {}

    /** A cell of each portal at most {@code reach} blocks from {@code centre} on the level. */
    @FunctionalInterface
    public interface Standing {
        List<Cell> near(String dimension, Cell centre, int reach);
    }

    public Gates(PortalBook book, Function<String, Side> sides) {
        this(book, sides, null);
    }

    /** The live dimensions of a server. */
    public static Gates of(PortalBook book, Function<String, WorldFeed> worlds) {
        return new Gates(book, id -> {
            WorldFeed feed = worlds.apply(id);
            return new Side(feed.world(), feed.scan());
        });
    }

    /** The same, where portals are built. */
    public Gates with(Yard yard) {
        return new Gates(book, sides, yard);
    }

    /** A world of one dimension with no portal known in it. */
    public static Gates none(WorldFeed only) {
        return of(new PortalBook(), id -> only);
    }
}
