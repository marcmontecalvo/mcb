package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** A player's {@code /mcb} orders: each is an intent of the {@link OrderDesk}, answered in a line of chat. */
public final class Commands {
    /** What {@code /mcb stop} takes in place of a name, for every bot. */
    public static final String ALL = "all";
    /** What the player typed names the bot under this, when it is not the first one that is meant. */
    public static final String COMPANION = "companion";
    private static final Pattern CELL = Pattern.compile("(-?\\d{1,8}) (-?\\d{1,4}) (-?\\d{1,8})");
    private static final String HELP = """
            /mcb come | follow [player] | stay | guard [player or place] | stop | resume
            /mcb goto <x y z, place or player> | home | places | remember <name> | forget <name>
            /mcb give <item> [count] | fetch <item> [count] | gather <item> <count> [store] | store | inventory
            /mcb build <name> | join <bot> [part] | device <name> <action> | attack <target> [weapon] | defense
            /mcb status | ask <anything>. For another bot: /mcb bot <name or all> <order>""";
    private static final Set<String> HOSTILE = Set.of("hostile", "hostiles", "nearest_hostile", "nearest-hostile");

    private final OrderDesk desk;
    private final World world;

    public Commands(OrderDesk desk, World world) {
        this.desk = desk;
        this.world = world;
    }

    /**
     * Carries out {@code /mcb <sub>} and gives the answer. An order goes to the bot named under {@link #COMPANION}, to each of them
     * for {@link #ALL}, and to the first when none is named; stop and join name theirs themselves. (Ask and ready have ways of their own.)
     *
     * @param given what the player typed, by the names of the command's arguments
     */
    public String run(Actor who, String sub, JsonObject given) {
        if (sub.equals("help")) return HELP;
        var bots = world.bots();
        if (bots.isEmpty()) return "Can't do that: no companion is here";
        String wanted = Json.text(given, COMPANION);
        given.remove(COMPANION);
        if (sub.equals("stop")) return stop(bots, wanted != null ? wanted : Json.text(given, "bot"));
        if (sub.equals("join")) return join(who, bots, Json.text(given, "bot"), Json.text(given, "part"));
        if (wanted == null) return order(who, bots.getFirst(), sub, given);
        var meant = meant(bots, wanted);
        if (meant.isEmpty()) return nobody(wanted, bots);
        return meant.stream().map(bot -> bot + ": " + order(who, bot, sub, given.deepCopy())).collect(Collectors.joining("\n"));
    }

    private String order(Actor who, String bot, String sub, JsonObject given) {
        String asks = who.name();
        return switch (sub) {
            case "status" -> answer(who, bot, sub, given, result -> Json.text(result, "explanation") + feeling(result));
            case "inventory" -> answer(who, bot, "status", given, Commands::carried);
            case "come" -> started(who, bot, "goto", Json.of("player", asks), "come to you");
            case "follow" -> {
                String player = player(Json.text(given, "player"), asks);
                yield started(who, bot, sub, Json.of("player", player), "follow " + you(player, asks));
            }
            case "stay" -> started(who, bot, "guard", Json.of("here", true), "stay here");
            case "guard" -> guard(who, bot, Json.text(given, "target"));
            case "home" -> started(who, bot, "goto", Json.of("place", "home"), "goto home");
            case "places" -> answer(who, bot, "list_places", given, result -> places(result.getAsJsonArray("places")));
            case "remember" -> answer(who, bot, "remember_place", given, result -> {
                var place = Json.object(result, "place");
                return "I'll remember this as " + Json.text(place, "name")
                        + (Json.has(place, "position") ? " (" + JobPlans.where(place.getAsJsonArray("position")) + ")" : "") + ".";
            });
            case "forget" -> answer(who, bot, "forget_place", given, result -> "I forgot " + Json.text(result, "forgot") + ".");
            case "give" -> started(who, bot, sub, given, "give you " + (given.has("count") ? given.get("count") + " " : "all the ") + Json.text(given, "item"));
            case "fetch" -> {
                var gather = Json.of("item", given.get("item"), "count", given.has("count") ? given.get("count") : 1, "bring", true);
                yield started(who, bot, "gather", gather, "fetch " + gather.get("count") + " " + Json.text(given, "item"));
            }
            case "store" -> started(who, bot, sub, given, "put everything away");
            case "resume" -> answer(who, bot, sub, given, result -> "Going on: " + result.getAsJsonArray("jobs").asList().stream()
                    .map(job -> Json.text(job.getAsJsonObject(), "intent")).collect(Collectors.joining(", then ")) + ".");
            case "defense" -> answer(who, bot, sub, given, result -> settings(Json.object(result, "defense")));
            case "goto" -> walk(who, bot, given);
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
            case "attack" -> attack(who, bot, Json.text(given, "target"), Json.text(given, "weapon"));
            default -> "Unknown command.";
        };
    }

    private static List<String> meant(List<String> bots, String wanted) {
        return wanted.equalsIgnoreCase(ALL) ? bots : bots.stream().filter(wanted::equalsIgnoreCase).toList();
    }

    private static String nobody(String wanted, List<String> bots) {
        return "Can't do that: no companion " + wanted + "; here: " + String.join(", ", bots);
    }

    /** Somebody online by that name, as the game spells it, or null. */
    private String online(String word) { return world.players().stream().filter(word::equalsIgnoreCase).findFirst().orElse(null); }

    /** The player named, or whoever asks when it is nobody or "me". */
    private String player(String named, String asks) {
        if (named == null || named.equalsIgnoreCase("me")) return asks;
        String there = online(named);
        return there == null ? named : there;
    }

    private static String you(String player, String asks) { return player.equalsIgnoreCase(asks) ? "you" : player; }

    /** Whoever asks, somebody online, else a place. */
    private String guard(Actor who, String bot, String target) {
        String player = target == null || target.equalsIgnoreCase("me") ? who.name() : online(target);
        return started(who, bot, "guard", player != null ? Json.of("player", player) : Json.of("place", target),
                "guard " + (player != null ? you(player, who.name()) : target.toLowerCase(Locale.ROOT)));
    }

    /** Coordinates, else somebody online, else a place. */
    private String walk(Actor who, String bot, JsonObject given) {
        String target = Json.text(given, "target");
        if (target == null) return started(who, bot, "goto", given, "goto " + given.get("x") + " " + given.get("y") + " " + given.get("z"));
        var cell = CELL.matcher(target.strip());
        if (cell.matches()) {
            return started(who, bot, "goto", Json.of("x", Integer.parseInt(cell.group(1)), "y", Integer.parseInt(cell.group(2)), "z",
                    Integer.parseInt(cell.group(3))), "goto " + target.strip());
        }
        String player = target.equalsIgnoreCase("me") ? who.name() : online(target);
        return started(who, bot, "goto", player != null ? Json.of("player", player) : Json.of("place", target), "goto " + (player != null ? player : target));
    }

    private static String feeling(JsonObject status) {
        var health = Json.number(status, "health");
        var food = Json.number(status, "food");
        return health == null || food == null ? "" : " Health " + Math.round(health.doubleValue()) + "/20, food " + food.intValue() + "/20.";
    }

    private static String carried(JsonObject status) {
        var held = Json.object(status, "inventory");
        return held.isEmpty() ? "I carry nothing." : "I carry " + held.entrySet().stream()
                .map(row -> row.getValue().getAsInt() + " " + JobPlans.words(row.getKey())).collect(Collectors.joining(", ")) + ".";
    }

    private static String places(JsonArray known) {
        if (known.isEmpty()) return "I know no places yet. Name one with /mcb remember <name>.";
        return "Places: " + known.asList().stream().map(JsonElement::getAsJsonObject).map(place -> {
            String in = Json.text(place, "dimension");
            return Json.text(place, "name") + " (" + JobPlans.where(place.getAsJsonArray("position"))
                    + (in == null || in.equals("minecraft:overworld") ? "" : ", " + JobPlans.words(in)) + ")";
        }).collect(Collectors.joining(", ")) + ".";
    }

    /**
     * Any player may stop a bot, whoever may command it. A bot by its name in any case, {@link #ALL}, or the only one there is
     * when nobody is named; with several it asks instead of guessing.
     */
    private String stop(List<String> bots, String wanted) {
        if (wanted == null && bots.size() > 1)
            return "Which companion? /mcb stop <" + String.join("|", bots) + "> or /mcb stop all.";
        var meant = wanted == null ? bots : meant(bots, wanted);
        if (meant.isEmpty()) return nobody(wanted, bots);
        meant.forEach(desk::stop);
        return "Stopped " + String.join(", ", meant) + ".";
    }

    /** Sends a bot, or every one, to work on the build that is going on, or to another part of it. */
    private String join(Actor who, List<String> bots, String wanted, String part) {
        var meant = meant(bots, wanted);
        if (meant.isEmpty()) return nobody(wanted, bots);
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
        String player = online(word);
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
