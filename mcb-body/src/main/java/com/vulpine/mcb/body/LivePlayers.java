package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Players;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;
import java.util.function.Function;

/** Who is on the server and where; server thread. Somebody on the death screen is where they died. */
final class LivePlayers implements Players {
    private final MinecraftServer server;
    private final Function<String, ServerPlayer> bodyPlayer;

    /** {@code bodyPlayer}: a body's living player, null while it has none. */
    LivePlayers(MinecraftServer server, Function<String, ServerPlayer> bodyPlayer) {
        this.server = server;
        this.bodyPlayer = bodyPlayer;
    }

    @Override
    public Optional<Player> find(String name) {
        return Optional.ofNullable(server.getPlayerList().getPlayerByName(name)).map(LivePlayers::player); // any case
    }

    @Override
    public Optional<Player> body(String bodyId) {
        return Optional.ofNullable(bodyPlayer.apply(bodyId)).map(LivePlayers::player);
    }

    private static Player player(ServerPlayer p) {
        return new Player(p.getName().getString(), LiveWorlds.name(p.level()), p.getX(), p.getY(), p.getZ(), p.onGround());
    }
}
