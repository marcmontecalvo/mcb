package com.vulpine.mcb.arena.mixin;

import com.vulpine.mcb.arena.TeamSkins;
import java.util.List;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerPlayerConnection;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** An entity taken from everybody who sees it and shown to them again, as a changed skin needs. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class TrackedEntityMixin implements TeamSkins.Reshown {
    @Shadow @Final private Set<ServerPlayerConnection> seenBy;

    @Shadow public abstract void removePlayer(ServerPlayer player);

    @Shadow public abstract void updatePlayer(ServerPlayer player);

    @Override
    public void mcbarena$reshow(Runnable between) {
        List<ServerPlayer> viewers = seenBy.stream().map(ServerPlayerConnection::getPlayer).toList();
        viewers.forEach(this::removePlayer);
        between.run();
        viewers.forEach(this::updatePlayer);
    }
}