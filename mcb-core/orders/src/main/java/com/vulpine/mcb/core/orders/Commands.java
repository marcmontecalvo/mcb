package com.vulpine.mcb.core.orders;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/** A player's {@code /mcb} orders: each is an intent of the {@link OrderDesk}, answered in a line of chat. */
public final class Commands {
    /** What {@code /mcb stop} takes in place of a name, for every bot. */
    public static final String ALL = "all";
    private static final Set<String> HOSTILE = Set.of("hostile", "hostiles", "nearest_hostile", "nearest-hostile");

    private final OrderDesk desk;
    private final World world;

    public Commands(OrderDesk desk, World world) {
        this.desk = desk;
        this.world = world;
    }

    /**
     * Carries out {@code /mcb <sub>} and gives the answer. All but stop and join go to the first bot. (Ask and ready have ways of
     * their own.)
     *
     * @param given what the player typed, by the names of the command's arguments
     */
    public String run(Actor who, String sub, JsonObject given) {
        var bots = world.bots();
        if (bots.isEmpty()) return "Can't do that: no companion is here";
        String bot = bots.getFirst();
        return switch (sub) {
            case "status" -> answer(who, bot, sub, given, result -> Json.text(result, "explanation"));
            case "defense" -> answer(who, bot, sub, given, result -> settings(Json.object(result, "defense")));
            case "goto" -> started(who, bot, sub, given, "goto " + given.get("x") + " " + given.get("y") + " " + given.get("z"));
            case "gather" -> started(who, bot, sub, given, "gather " + given.get("count") + " " + Json.text(given, "item")
                    + (Json.yes(given, "store") ? " for the base" : ""));
            case "build" -> {
                String template = Json.text(given, "name");
                yield started(who, bot, sub, Json.of("template", template), "build " + template);
            }
            case "device" -> {
                String device = Json.text(given, "name"), does = Json.text(given, "action");
                yield started(who, bot, sub, Json.of("device", device, "do", does), does + " " + device);
            }
            case "stop" -> stop(bots, Json.text(given, "bot"));
            case "join" -> join(who, bots, Json.text(given, "bot"), Json.text(given, "part"));
            case "attack" -> attack(who, bot, Json.text(given, "target"), Json.text(given, "weapon"));
            default -> "Unknown command.";
        };
    }

    /**
     * Any player may stop a bot, whoever may command it. A bot by its name in any case, {@link #ALL}, or the only one there is
     * when nobody is named; with several it asks instead of guessing.
     */
    private String stop(List<String> bots, String wanted) {
        if (wanted == null && bots.size() > 1)
            return "Which companion? /mcb stop <" + String.join("|", bots) + "> or /mcb stop all.";
        var meant = wanted == null || wanted.equals(ALL) ? bots : bots.stream().filter(wanted::equalsIgnoreCase).toList();
        if (meant.isEmpty()) return "Can't do that: no companion " + wanted + "; here: " + String.join(", ", bots);
        meant.forEach(desk::stop);
        return "Stopped " + String.join(", ", meant) + ".";
    }

    /** Sends a bot, or every one, to work on the build that is going on, or to another part of it. */
    private String join(Actor who, List<String> bots, String wanted, String part) {
        var meant = wanted.equals(ALL) ? bots : bots.stream().filter(wanted::equalsIgnoreCase).toList();
        if (meant.isEmpty()) return "Can't do that: no companion " + wanted + "; here: " + String.join(", ", bots);
        var on = new ArrayList<String>();
        for (String bot : meant) {
            var reply = desk.call(who, bot, "help", part == null ? new JsonObject() : Json.of("part", part), null);
            if (!Json.yes(reply, "ok")) return "Can't do that: " + (meant.size() > 1 ? bot + ": " : "") + Json.text(reply, "error");
            on.add(bot);
        }
        return "On the build: " + String.join(", ", on) + (part == null || part.equals(Arguments.ANYWHERE) ? "." : " (" + part + ").");
    }

    /** One word: somebody online first, else hostile (the nearest), else arena (every wave mob of the match), else a kind of mob. */
    private String attack(Actor who, String bot, String word, String weapon) {
        String player = world.players().stream().filter(word::equalsIgnoreCase).findFirst().orElse(null);
        var args = new JsonObject();
        String foe = word;
        if (player != null) {
            args.addProperty("player", player);
            foe = player;
        } else if (HOSTILE.contains(word.toLowerCase(Locale.ROOT))) {
            args.addProperty("nearest_hostile", true);
            foe = "the nearest hostile";
        } else if (word.equalsIgnoreCase("arena")) {
            args.addProperty("arena", true);
            foe = "every wave mob in the arena";
        } else {
            args.addProperty("mob", word);
        }
        if (weapon != null) args.addProperty("weapon", weapon);
        return started(who, bot, "attack", args, "attack " + foe + (weapon == null ? "" : " with " + weapon));
    }

    private String started(Actor who, String bot, String intent, JsonObject args, String what) {
        return answer(who, bot, intent, args, result -> "Started job " + Json.text(Json.object(result, "job"), "id") + ": " + what);
    }

    private String answer(Actor who, String bot, String intent, JsonObject args, Function<JsonObject, String> said) {
        var reply = desk.call(who, bot, intent, args, null);
        return Json.yes(reply, "ok") ? said.apply(Json.object(reply, "result")) : "Can't do that: " + Json.text(reply, "error");
    }

    private static String settings(JsonObject guard) {
        return "Defence: fall back below " + guard.get("floor_hearts").getAsString().replaceFirst("\\.0$", "") + " hearts, threats within "
                + whole(guard, "threat_radius") + " blocks, allies within " + whole(guard, "ally_radius") + ", base within "
                + whole(guard, "base_radius") + ".";
    }

    private static long whole(JsonObject from, String key) { return Math.round(from.get(key).getAsDouble()); }
}
