package com.vulpine.mcb.arena;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.body.PlayerKit;
import com.vulpine.mcb.core.arena.series.Field;
import java.util.HashSet;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** The live server under a series: its players, {@link ArenaRuntime}'s matches and {@link ArenaBots}. */
final class ArenaField implements Field {
    private static final Gson GSON = new Gson();

    private final MinecraftServer server;
    private final ArenaRuntime arenas;
    private final Supplier<ArenaBots> bots;

    ArenaField(MinecraftServer server, ArenaRuntime arenas, Supplier<ArenaBots> bots) {
        this.server = server;
        this.arenas = arenas;
        this.bots = bots;
    }

    private ArenaBots bots() {
        var now = bots.get();
        if (now == null) throw new Refused("no_bots: this server holds no bots");
        return now;
    }

    private ServerPlayer online(String name) { return server.getPlayerList().getPlayerByName(name); }

    @Override
    public Person person(String name) {
        var player = online(name);
        return player == null ? null
                : new Person(player.getName().getString(), !player.isDeadOrDying(), ArenaLobby.fake(player));
    }

    @Override public Bot body(String name) { return bots().body(name); }

    @Override
    public void say(String player, String text) {
        var to = online(player);
        if (to != null) to.sendSystemMessage(Component.literal(text).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }

    @Override
    public boolean carries(String name, JsonArray kit) {
        var player = online(name);
        if (player == null) return false;
        var held = new HashSet<String>();
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var stack = inventory.getItem(slot);
            if (!stack.isEmpty()) held.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        }
        return held.containsAll(ArenaRequests.kitItems(kit));
    }

    @Override
    public void dress(String name, JsonArray kit, boolean wear) {
        ask(() -> {
            var player = arenas.living(name);
            try {
                PlayerKit.check(player, ArenaRequests.seriesKit(kit, wear)).dress(player);
            } catch (PlayerKit.Refused refused) {
                throw new ArenaFail(refused.reason, refused.getMessage());
            }
            return null;
        });
    }

    @Override
    public void operator(String player, boolean on) { ask(() -> arenas.setOperator(player, on)); }

    @Override
    public JsonObject start(JsonObject request) { return json(ask(() -> arenas.startNow(request))); }

    @Override
    public JsonObject match(String arena) {
        var status = arenas.matchStatus(arena);
        return status == null ? null : json(status);
    }

    @Override public void stop(String arena) { ask(() -> arenas.stopMatch(arena)); }

    @Override public String attack(String bot, String arena) { return bots().attack(bot, arena); }

    @Override public Job job(String id) { return bots().job(id); }

    @Override public void halt(String bot) { bots().halt(bot); }

    @Override public void team(Side side) { bots().team(side); }

    @Override public void disband(String matchId) { bots().disband(matchId); }

    private static JsonObject json(Object answer) { return GSON.toJsonTree(answer).getAsJsonObject(); }

    /** The arena's refusals as the series knows them. */
    private static <T> T ask(Supplier<T> call) {
        try {
            return call.get();
        } catch (ArenaFail fail) {
            throw new Refused(fail.getMessage(), fail.issues);
        }
    }
}
