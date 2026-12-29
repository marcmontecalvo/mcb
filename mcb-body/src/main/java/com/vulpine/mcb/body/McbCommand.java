package com.vulpine.mcb.body;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.vulpine.mcb.arena.ArenaLobby;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DoubleArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * /mcb status|stop|ready|goto|gather|build|ask|attack|defense|menu|lobby. Open to every player (permission 0): menu
 * and lobby are the arena lobby's, the rest are orders to the companions; each knows who may do what ({@link ArenaLobby},
 * {@link com.vulpine.mcb.core.orders.Commands}).
 */
public final class McbCommand {
    private static final List<String> TEAMS = com.vulpine.mcb.core.arena.plan.PlanLimits.TEAM_NAMES;
    private static final List<String> MAPS = List.of("crossroads", "duel", "hall", "crash_site", "lagoon", "vault");
    private static final List<String> MODES = List.of("teams", "waves", "race");
    private static final List<String> TOGGLES = List.of("on", "off");
    private static final List<String> RESPAWN_MODES = List.of("elimination", "player", "team");
    private static final List<String> KITS = List.of("fighter", "archer", "tank", "skirmisher", "aeronaut", "breacher", "diver",
            "blinker", "lancer", "paladin", "random");
    private static final List<String> KIT_MODES = List.of("uniform", "per_team", "class_picker", "everyone_random",
            "random_shared");
    private static final List<String> ALLIED_MOBS = List.of("skeleton", "zombie", "pillager", "vindicator",
            "spider", "witch", "iron_golem", "blaze", "breeze");

    private static final String ALL = com.vulpine.mcb.core.orders.Commands.ALL;

    private McbCommand() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("mcb")
                .then(send("status"))
                // /mcb stop [name|all]: companions only; bare it means the only one, and asks when there are several
                .then(Commands.literal("stop")
                        .executes(context -> run(context.getSource(), "stop", Map.of()))
                        .then(Commands.literal(ALL).executes(context ->
                                run(context.getSource(), "stop", Map.of("bot", ALL))))
                        .then(Commands.argument("name", StringArgument.word())
                                .suggests(offer(server -> BodyHub.companionNames()))
                                .executes(context -> run(context.getSource(), "stop", Map.of(
                                        "bot", StringArgument.getString(context, "name"))))))
                // /mcb ready: a waiting arena match starts once every named player has said it
                .then(send("ready"))
                .then(Commands.literal("goto")
                        .then(coordinate("x").then(coordinate("y").then(coordinate("z").executes(context ->
                                run(context.getSource(), "goto", Map.of(
                                        "x", IntegerArgument.getInteger(context, "x"),
                                        "y", IntegerArgument.getInteger(context, "y"),
                                        "z", IntegerArgument.getInteger(context, "z"))))))))
                .then(Commands.literal("gather")
                        .then(Commands.argument("item", StringArgument.word())
                                .then(Commands.argument("count", IntegerArgument.integer(1, 2304)).executes(context ->
                                        run(context.getSource(), "gather", Map.of(
                                                "item", StringArgument.getString(context, "item"),
                                                "count", IntegerArgument.getInteger(context, "count"))))
                                        // ... and put it into the chests at the base
                                        .then(Commands.literal("store").executes(context ->
                                                run(context.getSource(), "gather", Map.of(
                                                        "item", StringArgument.getString(context, "item"),
                                                        "count", IntegerArgument.getInteger(context, "count"),
                                                        "store", true)))))))
                .then(Commands.literal("ask")
                        .then(Commands.argument("text", StringArgument.greedyString()).executes(context -> {
                            String text;
                            try { text = CompanionChat.requireText(StringArgument.getString(context, "text")); }
                            catch (IllegalArgumentException error) {
                                context.getSource().sendFailure(Component.literal("Ask 1 to 256 characters."));
                                return 0;
                            }
                            return run(context.getSource(), "ask", Map.of("text", text));
                        })))
                .then(Commands.literal("build")
                        .then(Commands.argument("name", StringArgument.word()).executes(context ->
                                run(context.getSource(), "build", Map.of(
                                        "name", StringArgument.getString(context, "name"))))))
                // /mcb join <bot|all> [part]: works with the bot that is building, on that part of the house first
                .then(Commands.literal("join")
                        .then(Commands.argument("bot", StringArgument.word())
                                .suggests(offer(server -> java.util.stream.Stream.concat(BodyHub.companionNames().stream(), java.util.stream.Stream.of(ALL)).toList()))
                                .executes(context -> run(context.getSource(), "join", Map.of(
                                        "bot", StringArgument.getString(context, "bot"))))
                                .then(Commands.argument("part", StringArgument.word())
                                        .suggests(words(com.vulpine.mcb.core.orders.Intents.parts()))
                                        .executes(context -> run(context.getSource(), "join", Map.of(
                                                "bot", StringArgument.getString(context, "bot"),
                                                "part", StringArgument.getString(context, "part")))))))
                // /mcb device <name> <on|off|open|shut|load|empty>: runs the nearest one that bots built
                .then(Commands.literal("device")
                        .then(Commands.argument("name", StringArgument.word())
                                .then(Commands.argument("action", StringArgument.word()).executes(context ->
                                        run(context.getSource(), "device", Map.of(
                                                "name", StringArgument.getString(context, "name"),
                                                "action", StringArgument.getString(context, "action")))))))
                // /mcb attack <player|mob|hostile|arena> [weapon]: one word, an online player's name first, else a kind of mob
                .then(Commands.literal("attack")
                        .then(Commands.argument("target", StringArgument.word())
                                .suggests(offer(McbCommand::playerNames))
                                .executes(context -> run(context.getSource(), "attack", Map.of(
                                        "target", StringArgument.getString(context, "target"))))
                                .then(Commands.argument("weapon", StringArgument.word()).executes(context ->
                                        run(context.getSource(), "attack", Map.of(
                                                "target", StringArgument.getString(context, "target"),
                                                "weapon", StringArgument.getString(context, "weapon")))))))
                // /mcb defense: the settings; floor <hearts> and radius <blocks> change them
                .then(Commands.literal("defense")
                        .executes(context -> run(context.getSource(), "defense", Map.of()))
                        .then(Commands.literal("floor")
                                .then(Commands.argument("hearts", DoubleArgument.doubleArg(0.5, 9.5)).executes(context ->
                                        run(context.getSource(), "defense", Map.of(
                                                "floor_hearts", DoubleArgument.getDouble(context, "hearts"))))))
                        .then(Commands.literal("radius")
                                .then(Commands.argument("blocks", IntegerArgument.integer(2, 32)).executes(context ->
                                        run(context.getSource(), "defense", Map.of(
                                                "threat_radius", IntegerArgument.getInteger(context, "blocks")))))))
                // /mcb menu: the arena lobby's game menu (the compass, G and the Esc screen open it too)
                .then(Commands.literal("menu").executes(context -> {
                    var player = context.getSource().getPlayer();
                    if (player == null) return 0;
                    com.vulpine.mcb.arena.ArenaLobby.openFor(player);
                    return 1;
                }))
                .then(lobbyCommand()));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> lobbyCommand() {
        return Commands.literal("lobby")
                .executes(context -> lobby(context.getSource(), Map.of("action", "status")))
                .then(lobbyAction("status"))
                .then(lobbyAction("play"))
                .then(lobbyAction("watch"))
                .then(lobbyAction("rematch"))
                .then(lobbyAction("spectate"))
                .then(lobbyAction("leave"))
                .then(lobbyAction("unready"))
                .then(lobbyAction("reopen"))
                .then(Commands.literal("ready")
                        .executes(context -> lobby(context.getSource(), Map.of("action", "ready")))
                        .then(Commands.argument("revision", IntegerArgument.integer(1)).executes(context ->
                                lobby(context.getSource(), Map.of(
                                        "action", "ready",
                                        "seen_revision", IntegerArgument.getInteger(context, "revision"))))))
                .then(Commands.literal("join")
                        .then(Commands.argument("team", StringArgument.word())
                                .suggests(words(TEAMS))
                                .executes(context -> lobby(context.getSource(), Map.of(
                                        "action", "join",
                                        "team", StringArgument.getString(context, "team"))))))
                .then(Commands.literal("map")
                        .then(Commands.argument("name", StringArgument.word())
                                .suggests(words(MAPS))
                                .executes(context -> lobby(context.getSource(), Map.of(
                                        "action", "map",
                                        "map", StringArgument.getString(context, "name"))))))
                .then(Commands.literal("mode")
                        .then(Commands.argument("mode", StringArgument.word())
                                .suggests(words(MODES))
                                .executes(context -> lobby(context.getSource(), Map.of(
                                        "action", "mode",
                                        "mode", StringArgument.getString(context, "mode"))))))
                .then(Commands.literal("uneven")
                        .then(Commands.argument("state", StringArgument.word())
                                .suggests(words(TOGGLES))
                                .executes(context -> lobby(context.getSource(), Map.of(
                                        "action", "uneven",
                                        "value", StringArgument.getString(context, "state"))))))
                .then(Commands.literal("respawns")
                        .then(Commands.argument("mode", StringArgument.word())
                                .suggests(words(RESPAWN_MODES))
                                .executes(context -> lobby(context.getSource(), Map.of(
                                        "action", "respawns",
                                        "respawn_mode", StringArgument.getString(context, "mode"),
                                        "respawn_count", 0)))
                                .then(Commands.argument("count", IntegerArgument.integer(0, 99)).executes(context ->
                                        lobby(context.getSource(), Map.of(
                                                "action", "respawns",
                                                "respawn_mode", StringArgument.getString(context, "mode"),
                                                "respawn_count", IntegerArgument.getInteger(context, "count")))))))
                .then(Commands.literal("host")
                        .then(Commands.argument("player", StringArgument.word())
                                .suggests(offer(McbCommand::playerNames))
                                .executes(context -> lobby(context.getSource(), Map.of(
                                        "action", "host",
                                        "player", StringArgument.getString(context, "player"))))))
                .then(Commands.literal("bot")
                        .then(Commands.literal("add")
                                .then(Commands.argument("team", StringArgument.word())
                                        .suggests(words(TEAMS))
                                        .executes(context -> lobby(context.getSource(), Map.of(
                                                "action", "bot_add",
                                                "team", StringArgument.getString(context, "team"))))
                                        .then(Commands.argument("name", StringArgument.word()).executes(context ->
                                                lobby(context.getSource(), Map.of(
                                                        "action", "bot_add",
                                                        "team", StringArgument.getString(context, "team"),
                                                        "name", StringArgument.getString(context, "name")))))))
                        .then(Commands.literal("rename")
                                .then(Commands.argument("bot", StringArgument.word())
                                        .then(Commands.argument("name", StringArgument.word()).executes(context ->
                                                lobby(context.getSource(), Map.of(
                                                        "action", "bot_rename",
                                                        "bot", StringArgument.getString(context, "bot"),
                                                        "name", StringArgument.getString(context, "name")))))))
                        .then(Commands.literal("move")
                                .then(Commands.argument("bot", StringArgument.word())
                                        .then(Commands.argument("team", StringArgument.word())
                                                .suggests(words(TEAMS))
                                                .executes(context -> lobby(context.getSource(), Map.of(
                                                        "action", "bot_move",
                                                        "bot", StringArgument.getString(context, "bot"),
                                                        "team", StringArgument.getString(context, "team")))))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("bot", StringArgument.word()).executes(context ->
                                        lobby(context.getSource(), Map.of(
                                                "action", "bot_remove",
                                                "bot", StringArgument.getString(context, "bot")))))))
                .then(Commands.literal("kit")
                        .then(Commands.argument("kit_id", StringArgument.word())
                                .suggests(words(KITS))
                                .executes(context -> lobby(context.getSource(), Map.of(
                                        "action", "kit_pick",
                                        "kit", StringArgument.getString(context, "kit_id"))))))
                .then(Commands.literal("kitmode")
                        .then(Commands.argument("mode", StringArgument.word())
                                .suggests(words(KIT_MODES))
                                .executes(context -> lobby(context.getSource(), Map.of(
                                        "action", "kit_mode",
                                        "mode", StringArgument.getString(context, "mode"))))))
                .then(Commands.literal("kitreroll")
                        .then(Commands.argument("state", StringArgument.word())
                                .suggests(words(TOGGLES))
                                .executes(context -> lobby(context.getSource(), Map.of(
                                        "action", "kit_reroll",
                                        "value", StringArgument.getString(context, "state"))))))
                .then(Commands.literal("mob")
                        .then(Commands.literal("add")
                                .then(Commands.argument("team", StringArgument.word())
                                        .suggests(words(TEAMS))
                                        .then(Commands.argument("mob", StringArgument.word())
                                                .suggests(words(ALLIED_MOBS))
                                                .executes(context -> lobby(context.getSource(), Map.of(
                                                        "action", "mob_add",
                                                        "team", StringArgument.getString(context, "team"),
                                                        "mob", StringArgument.getString(context, "mob"),
                                                        "count", 1)))
                                                .then(Commands.argument("count", IntegerArgument.integer(1, 32)).executes(context ->
                                                        lobby(context.getSource(), Map.of(
                                                                "action", "mob_add",
                                                                "team", StringArgument.getString(context, "team"),
                                                                "mob", StringArgument.getString(context, "mob"),
                                                                "count", IntegerArgument.getInteger(context, "count"))))))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("group_id", StringArgument.word()).executes(context ->
                                        lobby(context.getSource(), Map.of(
                                                "action", "mob_remove",
                                                "group_id", StringArgument.getString(context, "group_id")))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> lobbyAction(String action) {
        return Commands.literal(action).executes(context ->
                lobby(context.getSource(), Map.of("action", action)));
    }

    /** Online player names, for tab completion of a target. */
    private static List<String> playerNames(MinecraftServer server) {
        return List.of(server.getPlayerList().getPlayerNamesArray());
    }

    private static SuggestionProvider<CommandSourceStack> words(List<String> words) {
        return offer(server -> words);
    }

    /** Tab completion the server works out. The game refuses a plain Brigadier provider when a player joins. */
    private static SuggestionProvider<CommandSourceStack> offer(Function<MinecraftServer, ? extends Iterable<String>> words) {
        return SuggestionProviders.serverOnly((server, context, builder) ->
                SuggestionContext.suggest(words.apply(server), builder));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> send(String sub) {
        return Commands.literal(sub).executes(context -> run(context.getSource(), sub, Map.of()));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, Integer> coordinate(String name) {
        return Commands.argument(name, IntegerArgument.integer(-30_000_000, 30_000_000));
    }

    private static int run(CommandSourceStack source, String sub, Map<String, Object> args) {
        var player = source.getPlayer();
        if (player == null) return 0; // console and command blocks are not players
        String answer = BodyHub.playerCommand(player, sub, args);
        player.sendSystemMessage(Component.literal(answer != null ? answer : "Sent."));
        return 1;
    }

    /** The lobby answers for itself, in chat or on a screen. */
    private static int lobby(CommandSourceStack source, Map<String, Object> asked) {
        var player = source.getPlayer();
        if (player == null) return 0;
        ArenaLobby.asked(player, asked);
        return 1;
    }
}
