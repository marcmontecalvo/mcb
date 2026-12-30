package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The arguments of an intent, checked and brought into one form: ids with their namespace, one {@code target}, every
 * default filled in. What is wrong is a {@link Refused} that names it, in words a model can act on.
 */
final class Arguments {
    static final int SAY_MAX = 256;
    /** A full inventory of stacks of 64. */
    static final int MAX_COUNT = 2304;
    private static final int COORD = 30_000_000;
    private static final int Y_MIN = -64, Y_MAX = 320;
    private static final int REASON_MAX = 160;
    private static final int MAX_TTL_S = 300;
    private static final List<String> TACTICS = List.of("auto", "focus", "protect", "regroup", "split", "kite", "hold", "flank");
    private static final List<String> DEVICE_DOES = List.of("on", "off", "open", "shut", "load", "empty", "fire");
    /** What the build job takes, and no part at all. */
    static final String ANYWHERE = "anywhere";
    static final List<String> PARTS = List.of("north", "south", "east", "west", "upstairs", "downstairs", "roof", ANYWHERE);
    private static final List<String> LOG_LEVELS = List.of("lab", "live");
    /** Words a player says for a group of items. "wood" is any log, whichever is closest. */
    private static final Map<String, String> GROUPS = Map.of("wood", "#minecraft:logs", "log", "#minecraft:logs",
            "logs", "#minecraft:logs", "plank", "#minecraft:planks", "planks", "#minecraft:planks");
    private static final Map<String, String> DIMENSIONS = Map.of("overworld", "minecraft:overworld", "nether", "minecraft:the_nether");
    private static final Pattern PLAYER = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern FOE = Pattern.compile("[A-Za-z0-9_:-]{1,64}");
    private static final Pattern ITEM = Pattern.compile("(?:minecraft:)?([a-z0-9_]{1,64})");
    private static final Pattern ARENA = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private static final Pattern TEMPLATE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,79}");
    private static final Pattern PLACE = Pattern.compile("[a-z0-9][a-z0-9 _-]{0,31}");
    private static final Pattern JOB_ID = Pattern.compile("[A-Za-z0-9_.:-]{1,80}");

    private final String intent;
    private final JsonObject from;
    private final JsonObject out = new JsonObject();

    private Arguments(String intent, JsonObject from) {
        this.intent = intent;
        this.from = from;
    }

    /** @throws Refused for an unknown intent or argument, and for a value that will not do */
    static JsonObject check(String intent, JsonObject args) {
        if (!Intents.known(intent)) throw new Refused("Unknown intent '" + intent + "'; use one of " + Intents.names());
        var from = args == null ? new JsonObject() : args;
        var allowed = Intents.properties(intent);
        for (String key : from.keySet().stream().sorted().toList())
            if (!allowed.has(key)) throw new Refused("Unknown argument '" + key + "' for " + intent);
        return new Arguments(intent, from).read();
    }

    private JsonObject read() {
        switch (intent) {
            case "say" -> { say(); put("to", has("to") ? player("to") : null); }
            case "team_say" -> say();
            case "tactic" -> tactic();
            case "remember_place" -> spot();
            case "forget_place" -> put("name", place("name"));
            case "job_status" -> put("job_id", text("job_id", JOB_ID, "a job id"));
            case "defense" -> defense();
            case "log_level" -> level("level");
            case "goto" -> { target(); dimension(); put("radius", whole("radius", 1, 8, 2)); }
            case "guard" -> { post(); put("distance", whole("distance", 2, 8, 3)); }
            case "follow" -> { put("player", player("player")); put("distance", whole("distance", 2, 8, 3)); }
            case "gather" -> { put("item", item()); put("count", whole("count", 1, MAX_COUNT, 0)); flag("store"); bring(); }
            case "give" -> { put("item", item()); put("count", whole("count", 1, MAX_COUNT, null)); put("player", has("player") ? player("player") : null); }
            case "build" -> build();
            case "help" -> { put("whose", has("whose") ? player("whose") : null); put("part", part()); }
            case "device" -> device();
            case "portal" -> { end("at", ""); end("to", "to_"); }
            case "attack" -> attack();
            default -> { } // status, list_places, team_status, stop, resume, store: nothing to say
        }
        if (Intents.job(intent)) {
            String when = has("when") ? Json.text(from, "when") : "now";
            if (when == null || !when.equals("now") && !when.equals("next")) throw new Refused("when must be \"now\" or \"next\"");
            put("when", when);
            level("log");
        }
        return out;
    }

    // ---- one value

    private boolean has(String key) { return Json.has(from, key); }

    private void put(String key, Object value) { out.add(key, Json.tree(value)); }

    /** A whole number in this range, 64.0 of a model too; {@code otherwise} when it is not given. */
    private Integer whole(String key, int low, int high, Integer otherwise) {
        Double value = has(key) ? number(key) : otherwise == null ? null : Double.valueOf(otherwise);
        if (value == null && !has(key)) return null;
        if (value == null || value != Math.rint(value) || value < low || value > high)
            throw new Refused(key + " must be an integer from " + low + " to " + high);
        return value.intValue();
    }

    private Double number(String key) {
        var value = Json.number(from, key);
        return value == null ? null : value.doubleValue();
    }

    private static String match(String value, Pattern pattern, String key, String what) {
        if (value == null || !pattern.matcher(value).matches()) throw new Refused(key + " must be " + what);
        return value;
    }

    private String text(String key, Pattern pattern, String what) { return match(Json.text(from, key), pattern, key, what); }

    private String player(String key) { return text(key, PLAYER, "a player name (letters, digits, _; 1-16)"); }

    /** One end of a portal: a position, whose dimension may be told, or a named place; left out when neither is given. */
    private void end(String name, String before) {
        var at = cell(before);
        String place = before + "place", dimension = before + "dimension";
        if (at != null && has(place)) throw new Refused("give " + before + "x/y/z or " + place + ", not both");
        if (at == null && has(dimension)) throw new Refused(dimension + " goes with " + before + "x/y/z");
        if (at == null && !has(place)) return;
        var end = at != null ? Json.of("pos", at) : Json.of("place", place(place));
        if (has(dimension)) end.addProperty("dimension", dimension(dimension));
        out.add(name, end);
    }

    private String place(String key) {
        return match(said(key), PLACE, key, "a place name (a-z, digits, space, _ -)");
    }

    private String said(String key) {
        String value = Json.text(from, key);
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    private static String flat(String text) { return String.join(" ", text.strip().split("\\s+")); }

    /** x, y and z as a cell, or null when none is given. */
    private JsonArray cell() { return cell(""); }

    /** The same of arguments that begin with {@code before}. */
    private JsonArray cell(String before) {
        String x = before + "x", y = before + "y", z = before + "z";
        long given = List.of(x, y, z).stream().filter(this::has).count();
        if (given == 0) return null;
        if (given != 3) throw new Refused("give all of " + x + ", " + y + " and " + z);
        var at = new JsonArray();
        at.add(whole(x, -COORD, COORD, null));
        at.add(whole(y, Y_MIN, Y_MAX, null));
        at.add(whole(z, -COORD, COORD, null));
        return at;
    }

    private String id(String said, String wrong) {
        var found = ITEM.matcher(said);
        if (!found.matches()) throw new Refused(wrong);
        return found.group(1);
    }

    private String weapon() {
        return has("weapon") ? "minecraft:" + id(said("weapon"), "weapon must be an item id such as iron_sword or bow") : null;
    }

    private void level(String key) {
        if (!has(key)) return;
        String level = said(key);
        if (!LOG_LEVELS.contains(level)) throw new Refused(key + " must be one of " + String.join(", ", LOG_LEVELS));
        put(key, level);
    }

    // ---- one intent

    private void say() {
        String text = Json.text(from, "text");
        text = text == null ? "" : flat(text); // one line
        if (text.isEmpty() || text.length() > SAY_MAX) throw new Refused("text must be 1 to " + SAY_MAX + " characters");
        put("text", text);
    }

    /** Which dimension the position is in, or the whole goal. */
    private void dimension() {
        if (has("dimension")) out.getAsJsonObject("target").addProperty("dimension", dimension("dimension"));
    }

    private String dimension(String key) {
        String id = DIMENSIONS.get(said(key).replaceFirst("^minecraft:", "").replaceFirst("^the[ _]", ""));
        if (id == null) throw new Refused(key + " must be one of overworld, nether");
        return id;
    }

    /** Exactly one of a position, a named place and a player; a walk may name only a dimension ({@link #dimension}). */
    private void target() {
        var at = cell();
        if (intent.equals("goto") && has("dimension")) {
            if (has("place") || has("player")) throw new Refused("dimension goes with x/y/z or alone");
            put("target", at == null ? new JsonObject() : Json.of("pos", at));
            return;
        }
        int forms = (at != null ? 1 : 0) + (has("place") ? 1 : 0) + (has("player") ? 1 : 0);
        if (forms != 1) throw new Refused(intent + " needs exactly one target: x/y/z, place or player" + (intent.equals("goto") ? ", or a dimension" : intent.equals("guard") ? ", or here" : ""));
        put("target", at != null ? Json.of("pos", at) : has("place") ? Json.of("place", place("place")) : Json.of("player", player("player")));
    }

    /** A place to name: where whoever asks stands when no position is given. */
    private void spot() {
        put("name", place("name"));
        out.add("pos", cell());
        if (!has("dimension")) return;
        if (!Json.has(out, "pos")) throw new Refused("dimension goes with x/y/z");
        put("dimension", dimension("dimension"));
    }

    /** What to guard: a walk's target, or the spot the bot stands on. */
    private void post() {
        flag("here");
        if (!Json.has(out, "here")) target();
        else if (has("x") || has("y") || has("z") || has("place") || has("player")) throw new Refused("here goes with no other target");
    }

    /** What it brings to the player it does not put away as well. */
    private void bring() {
        flag("bring");
        if (Json.has(out, "bring") && Json.has(out, "store")) throw new Refused("give bring or store, not both");
    }

    /** An item id, or a group of items as a tag: {@code #minecraft:logs} is any wood. */
    private String item() {
        String said = said("item");
        said = GROUPS.getOrDefault(said, said);
        boolean tag = said.startsWith("#");
        return (tag ? "#" : "") + "minecraft:" + id(tag ? said.substring(1) : said,
                "item must be a Minecraft item id such as oak_log, or a group such as #minecraft:logs");
    }

    private void build() {
        put("template", text("template", TEMPLATE, "a template name from builds/"));
        out.add("origin", cell());
        Integer rotation = whole("rotation", 0, 270, 0);
        if (rotation % 90 != 0) throw new Refused("rotation must be 0, 90, 180 or 270");
        put("rotation", rotation);
        String part = part();
        if (part != null) put("part", part);
        if (has("helpers")) out.add("helpers", helpers());
        flag("chests");
    }

    /** One that is off unless it is said. */
    private void flag(String key) {
        if (!has(key)) return;
        if (!from.get(key).isJsonPrimitive() || !from.getAsJsonPrimitive(key).isBoolean()) throw new Refused(key + " must be true or false");
        if (from.get(key).getAsBoolean()) put(key, true);
    }

    /** Where in a build to work; "anywhere" is no part. */
    private String part() {
        if (!has("part")) return null;
        String part = said("part");
        if (!PARTS.contains(part)) throw new Refused("part must be one of " + String.join(", ", PARTS));
        return part;
    }

    /** The bots that are to help, by name; "all" for every other one. */
    private JsonArray helpers() {
        if (!(from.get("helpers") instanceof JsonArray names) || names.size() > 16) throw new Refused("helpers must be a list of bot names");
        var out = new JsonArray();
        for (var name : names) {
            String said = name.isJsonPrimitive() ? name.getAsString() : null;
            out.add(match(said, PLAYER, "helpers", "a list of bot names, or [\"all\"]"));
        }
        return out;
    }

    private void device() {
        String does = Json.text(from, "do");
        if (does == null || !DEVICE_DOES.contains(does)) throw new Refused("do must be one of " + String.join(", ", DEVICE_DOES));
        var into = cell();
        if (has("item")) {
            text("item", ITEM, "an item id");
            if (!does.equals("load") && !does.equals("empty")) throw new Refused("item is only for load and empty");
        } else if (has("count")) {
            throw new Refused("count needs an item");
        }
        if (into != null && !does.equals("empty")) throw new Refused("x, y and z are the chest to empty into, only for empty");
        put("device", text("device", TEMPLATE, "a device's name"));
        put("do", does);
        put("item", Json.text(from, "item"));
        put("count", whole("count", 1, MAX_COUNT, null));
        out.add("into", into);
    }

    /** One foe: a player by name, the nearest mob of a kind, the nearest hostile, or every wave mob of an arena's match. */
    private void attack() {
        if (has("nearest_hostile") && !Json.isBoolean(from.get("nearest_hostile"))) throw new Refused("nearest_hostile must be true or false");
        var forms = new ArrayList<JsonObject>();
        if (has("player")) forms.add(Json.of("player", player("player")));
        if (has("mob")) forms.add(Json.of("mob", mob()));
        if (Json.yes(from, "nearest_hostile")) forms.add(Json.of("nearest_hostile", true));
        if (has("arena")) forms.add(Json.of("arena", arena()));
        if (forms.size() != 1) throw new Refused("attack needs exactly one target: player, mob, nearest_hostile or arena");
        out.add("target", forms.getFirst());
        put("weapon", weapon());
    }

    private String mob() {
        String kind = id(said("mob"), "mob must be an entity type such as zombie or cow");
        if (kind.equals("player")) throw new Refused("to attack a player use player (their name), not mob");
        return "minecraft:" + kind;
    }

    /** An arena's name, or true for the one the bot stands in. */
    private Object arena() {
        if (Json.yes(from, "arena")) return true;
        return text("arena", ARENA, "an arena's name (lowercase letters, digits, - and _, at most 32) or true for the arena the bot stands in");
    }

    private void tactic() {
        if (from.isEmpty()) return;
        String mode = Json.text(from, "mode");
        if (mode == null || !TACTICS.contains(mode)) throw new Refused("mode must be one of " + String.join(", ", TACTICS));
        String target = has("target") ? match(Json.text(from, "target") == null ? null : Json.text(from, "target").strip(), FOE, "target",
                "a player name, mob type, or entity uuid") : null;
        String ally = has("ally") ? player("ally") : null;
        var at = cell();
        String reason = has("reason") ? Json.text(from, "reason") : "";
        if (reason == null) throw new Refused("reason must be a string");
        reason = flat(reason);
        if (mode.equals("focus") && target == null) throw new Refused("focus tactic requires a target");
        if (mode.equals("protect") && ally == null) throw new Refused("protect tactic requires an ally");
        if (mode.equals("regroup") && ally == null && at == null) throw new Refused("regroup tactic requires an ally or x/y/z");
        put("mode", mode);
        if (target != null) put("target", target);
        if (ally != null) put("ally", ally);
        if (at != null) out.add("pos", at);
        if (has("weapon")) put("weapon", weapon());
        if (!reason.isEmpty()) put("reason", reason.length() > REASON_MAX ? reason.substring(0, REASON_MAX) : reason);
        if (has("ttl_s")) put("ttl_s", whole("ttl_s", 0, MAX_TTL_S, null));
    }

    /** Changes to the guard's settings; hearts become health points. */
    private void defense() {
        if (has("floor_hearts")) {
            Double hearts = number("floor_hearts");
            if (hearts == null || hearts < 0.5 || hearts > 9.5 || hearts * 2 % 1 != 0)
                throw new Refused("floor_hearts must be 0.5 to 9.5 in half hearts");
            put("floor_health", (int) (hearts * 2));
        }
        if (has("threat_radius")) put("threat_radius", whole("threat_radius", 2, 32, null));
        if (has("ally_radius")) put("ally_radius", whole("ally_radius", 0, 64, null));
        if (has("base_radius")) put("base_radius", whole("base_radius", 0, 256, null));
    }
}
