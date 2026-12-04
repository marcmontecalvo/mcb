package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Players;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;
import java.util.function.Function;

/** Who is on the server and where; server thread. Somebody on the death screen is where they died. */
final class LivePlayers implements Players {
    private final Function<String, Optional<Player>> online;
    private final Function<String, Optional<Player>> bodies;

    /** {@code bodyPlayer}: a body's living player, null while it has none. */
    LivePlayers(MinecraftServer server, Function<String, ServerPlayer> bodyPlayer) {
        // Read afresh on every call: a player who relogs is a new object under the same name.
        this(name -> Optional.ofNullable(server.getPlayerList().getPlayerByName(name)).map(LivePlayers::player), // any case
                id -> Optional.ofNullable(bodyPlayer.apply(id)).map(LivePlayers::player));
    }

    /** The lookups themselves; each is asked again on every call and nothing is kept between them. */
    LivePlayers(Function<String, Optional<Player>> online, Function<String, Optional<Player>> bodies) {
        this.online = online;
        this.bodies = bodies;
    }

    @Override
    public Optional<Player> find(String name) {
        return online.apply(name);
    }

    @Override
    public Optional<Player> body(String bodyId) {
        return bodies.apply(bodyId);
    }

    private static Player player(ServerPlayer p) {
        return new Player(p.getName().getString(), LiveWorlds.name(p.level()), p.getX(), p.getY(), p.getZ(), p.onGround());
    }
}
