package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.function.Function;

/** What a job that goes from one dimension to another needs: the portals bodies know, and each dimension as it is. */
public record Gates(PortalBook book, Function<String, Side> sides) {
    /** One dimension: its blocks, and where those of a kind are. */
    public record Side(WorldView world, WorldScan scan) {}

    /** The live dimensions of a server. */
    public static Gates of(PortalBook book, Function<String, WorldFeed> worlds) {
        return new Gates(book, id -> {
            WorldFeed feed = worlds.apply(id);
            return new Side(feed.world(), feed.scan());
        });
    }

    /** A world of one dimension with no portal known in it. */
    public static Gates none(WorldFeed only) {
        return of(new PortalBook(), id -> only);
    }
}
