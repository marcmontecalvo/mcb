package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.WorldFeed;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps the chunks of a job's site loaded and ticking, however far its bodies are from them. The tickets run out by
 * themselves and are renewed while the job runs, so nothing is left behind by a job that ends or a server that dies, and
 * what is read right after a job (its last snapshot) still finds the site there. Server thread only.
 */
final class SiteChunks {
    /** How long a site stays after its last renewal, and how often it is renewed. */
    static final int STAYS_TICKS = 1200, RENEW_TICKS = 200;
    /** The ring round a chunk its ticket reaches: with two, the chunk itself ticks its blocks and entities. */
    private static final int RADIUS = 2;

    private static final TicketType SITE = new TicketType(STAYS_TICKS,
            TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
    private static final List<Hold> HOLDS = new ArrayList<>();

    private SiteChunks() {}

    private record Hold(ServerLevel level, List<ChunkPos> chunks) {
        void renew() {
            for (var chunk : chunks) level.getChunkSource().addTicketWithRadius(SITE, chunk, RADIUS);
        }
    }

    /** At mod start, before the registries freeze. */
    static void register() {
        Registry.register(BuiltInRegistries.TICKET_TYPE, Identifier.fromNamespaceAndPath("mcb-body", "site"), SITE);
    }

    static WorldFeed.Watch hold(ServerLevel level, Box box) {
        var hold = new Hold(level, chunks(box));
        HOLDS.add(hold);
        hold.renew();
        return () -> HOLDS.removeIf(other -> other == hold);
    }

    /** The chunks a box touches. */
    static List<ChunkPos> chunks(Box box) {
        var out = new ArrayList<ChunkPos>();
        for (int x = box.min().x() >> 4; x <= box.max().x() >> 4; x++)
            for (int z = box.min().z() >> 4; z <= box.max().z() >> 4; z++) out.add(new ChunkPos(x, z));
        return out;
    }

    static void tick(long tick) {
        if (tick % RENEW_TICKS == 0) HOLDS.forEach(Hold::renew);
    }

    /** The server stops: nothing is held any more. */
    static void clear() {
        HOLDS.clear();
    }
}
