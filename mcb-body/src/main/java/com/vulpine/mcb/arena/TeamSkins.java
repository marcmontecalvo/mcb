package com.vulpine.mcb.arena;

import com.google.common.collect.ImmutableMultimap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import com.vulpine.mcb.arena.mixin.ChunkMapAccessor;
import com.vulpine.mcb.arena.mixin.PlayerProfileAccessor;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.level.ServerPlayer;

/**
 * The skin a bot wears in a match: its team's, for the teams that have one. A client shows another player's skin only
 * when Mojang signed it, so the two pictures ({@code mcb-body/skins}) were signed once and {@code team-skins.json} holds
 * what came back. A person keeps their own skin.
 */
public final class TeamSkins {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("mcb-arena");
    private static final String TEXTURES = "textures";
    private static final Map<String, Property> SKINS = read();
    /** What each dressed bot looked like before; a body that is gone takes its entry along. Server thread only. */
    private static final Map<ServerPlayer, GameProfile> OWN = new WeakHashMap<>();

    private TeamSkins() { }

    /** The team's signed skin, or null when it has none. */
    public static Property of(String team) { return SKINS.get(team); }

    /** The profile with the team's skin in place of its own; the profile itself when the team has none. */
    public static GameProfile dressed(GameProfile profile, String team) {
        Property skin = of(team);
        if (skin == null) return profile;
        var properties = ImmutableMultimap.<String, Property>builder();
        profile.properties().forEach((name, property) -> {
            if (!name.equals(TEXTURES)) properties.put(name, property);
        });
        properties.put(TEXTURES, skin);
        return new GameProfile(profile.id(), profile.name(), new PropertyMap(properties.build()));
    }

    /** Puts the team's skin on a bot. */
    static void wear(ServerPlayer bot, String team) {
        GameProfile own = OWN.getOrDefault(bot, bot.getGameProfile());
        GameProfile dressed = dressed(own, team);
        if (dressed == own) {
            takeOff(bot);
            return;
        }
        OWN.put(bot, own);
        show(bot, dressed);
    }

    /** Gives a bot its own skin back. */
    static void takeOff(ServerPlayer bot) {
        GameProfile own = OWN.remove(bot);
        if (own != null) show(bot, own);
    }

    /** A client reads a skin when it first sees the player, so everybody who sees this one is shown it anew. */
    private static void show(ServerPlayer bot, GameProfile profile) {
        if (bot.getGameProfile().equals(profile)) return;
        ((PlayerProfileAccessor) bot).mcbarena$setGameProfile(profile);
        Runnable tell = () -> {
            var players = bot.level().getServer().getPlayerList();
            players.broadcastAll(new ClientboundPlayerInfoRemovePacket(List.of(bot.getUUID())));
            players.broadcastAll(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(bot)));
        };
        Object tracked = ((ChunkMapAccessor) bot.level().getChunkSource().chunkMap).mcbarena$entityMap().get(bot.getId());
        if (tracked instanceof Reshown seen) seen.mcbarena$reshow(tell);
        else tell.run();
        LOG.info("{} wears {}", bot.getGameProfile().name(), SKINS.entrySet().stream()
            .filter(e -> profile.properties().get(TEXTURES).contains(e.getValue())).map(e -> "the " + e.getKey() + " team skin")
            .findFirst().orElse("its own skin"));
    }

    /** What the server's entity tracking can do besides: take an entity from its viewers and show it to them again. */
    public interface Reshown {
        void mcbarena$reshow(Runnable between);
    }

    private static Map<String, Property> read() {
        try (var in = new InputStreamReader(Objects.requireNonNull(
            TeamSkins.class.getResourceAsStream("/mcb/team-skins.json"), "team-skins.json"), StandardCharsets.UTF_8)) {
            Map<String, Property> skins = new HashMap<>();
            JsonParser.parseReader(in).getAsJsonObject().entrySet().forEach(e -> {
                JsonObject skin = e.getValue().getAsJsonObject();
                skins.put(e.getKey(), new Property(TEXTURES, skin.get("value").getAsString(), skin.get("signature").getAsString()));
            });
            return Map.copyOf(skins);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}